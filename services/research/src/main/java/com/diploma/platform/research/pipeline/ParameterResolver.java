package com.diploma.platform.research.pipeline;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.diploma.platform.research.fetch.UrlFetcher;
import com.diploma.platform.research.llm.LlmClient;
import com.diploma.platform.research.llm.LlmRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

/**
 * Fills operation parameters from request context. Missing required values stay empty
 * so the gap check can ask for them.
 */
@Component
public class ParameterResolver {

    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)\\b([A-Za-z_][A-Za-z0-9_]*)\\s*[:=]\\s*(\"[^\"]+\"|'[^']+'|[^\\s,;]+)");
    private static final Pattern LATITUDE = Pattern.compile(
            "(?i)\\b(?:latitude|lat)\\s*[:=]?\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern LONGITUDE = Pattern.compile(
            "(?i)\\b(?:longitude|lon|lng)\\s*[:=]?\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern PLACE = Pattern.compile(
            "(?iu)\\b(?:for|in|near|в|для|город)\\s+([\\p{L}][\\p{L}\\- ]{1,40})");
    private static final Pattern TICKER = Pattern.compile("\\b[A-Z0-9]{4,20}\\b");
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");
    private static final Set<String> STOPWORDS = Set.of(
            "open", "meteo", "openmeteo", "weather", "current", "forecast", "api", "connector",
            "live", "poll", "the", "a", "an", "for", "of", "and", "http", "https", "every",
            "seconds", "second", "minutes", "minute", "temperature", "data", "source", "openapi",
            "погода", "прогноз", "текущая", "коннектор");

    private final UrlFetcher urlFetcher;
    private final LlmClient llmClient;
    private final ObjectMapper jsonMapper;

    public ParameterResolver(UrlFetcher urlFetcher, LlmClient llmClient, ObjectMapper jsonMapper) {
        this.urlFetcher = urlFetcher;
        this.llmClient = llmClient;
        this.jsonMapper = jsonMapper;
    }

    public Map<String, String> resolve(
            JsonNode apiModel,
            JsonNode operation,
            String userIntent,
            String connectorName,
            Map<String, String> paramsHints) {
        Map<String, String> resolved = new LinkedHashMap<>();
        if (paramsHints != null) {
            paramsHints.forEach((key, value) -> {
                if (notBlank(key) && notBlank(value)) {
                    resolved.put(key.trim(), value.trim());
                }
            });
        }
        if (operation == null || operation.isMissingNode()) {
            return Map.copyOf(resolved);
        }

        Set<String> authNames = authParamNames(apiModel);
        List<JsonNode> parameters = parameters(operation);
        String context = joinContext(userIntent, connectorName);

        for (JsonNode parameter : parameters) {
            String name = text(parameter, "name");
            if (name == null || authNames.contains(name) || notBlank(resolved.get(name))) {
                continue;
            }
            String assigned = assignment(context, name);
            if (assigned != null) {
                resolved.put(name, assigned);
            }
        }

        fillCoordinateAliases(resolved, context);
        fillDefaults(parameters, authNames, resolved);
        fillTicker(parameters, authNames, resolved, context);
        fillPlace(parameters, authNames, resolved, userIntent, connectorName);
        fillCurrentWeather(parameters, resolved, userIntent);
        fillFromLlm(parameters, authNames, resolved, userIntent, connectorName);
        return Map.copyOf(resolved);
    }

    private void fillCoordinateAliases(Map<String, String> resolved, String context) {
        if (!notBlank(resolved.get("latitude"))) {
            String latitude = firstGroup(LATITUDE, context);
            if (latitude != null) {
                resolved.put("latitude", latitude);
            }
        }
        if (!notBlank(resolved.get("lat")) && notBlank(resolved.get("latitude"))) {
            resolved.put("lat", resolved.get("latitude"));
        }
        if (!notBlank(resolved.get("longitude"))) {
            String longitude = firstGroup(LONGITUDE, context);
            if (longitude != null) {
                resolved.put("longitude", longitude);
            }
        }
        if (!notBlank(resolved.get("lon")) && notBlank(resolved.get("longitude"))) {
            resolved.put("lon", resolved.get("longitude"));
        }
        if (!notBlank(resolved.get("lng")) && notBlank(resolved.get("longitude"))) {
            resolved.put("lng", resolved.get("longitude"));
        }
    }

    private void fillDefaults(List<JsonNode> parameters, Set<String> authNames, Map<String, String> resolved) {
        for (JsonNode parameter : parameters) {
            String name = text(parameter, "name");
            if (name == null || authNames.contains(name) || notBlank(resolved.get(name))) {
                continue;
            }
            if (!parameter.path("required").asBoolean(false)) {
                continue;
            }
            String fallback = firstNonBlank(text(parameter, "default"), text(parameter.path("schema"), "default"));
            if (fallback != null) {
                resolved.put(name, fallback);
            }
        }
    }

    private void fillTicker(
            List<JsonNode> parameters,
            Set<String> authNames,
            Map<String, String> resolved,
            String context) {
        String ticker = null;
        for (JsonNode parameter : parameters) {
            String name = text(parameter, "name");
            if (name == null || authNames.contains(name)) {
                continue;
            }
            if (!"symbol".equalsIgnoreCase(name) && !"ticker".equalsIgnoreCase(name)) {
                continue;
            }
            if (notBlank(resolved.get(name))) {
                continue;
            }
            if (ticker == null) {
                ticker = firstTicker(context);
            }
            if (ticker != null) {
                resolved.put(name, ticker);
            }
        }
    }

    private void fillPlace(
            List<JsonNode> parameters,
            Set<String> authNames,
            Map<String, String> resolved,
            String userIntent,
            String connectorName) {
        boolean needsLatitude = missingCoordinate(parameters, authNames, resolved, "latitude", "lat");
        boolean needsLongitude = missingCoordinate(parameters, authNames, resolved, "longitude", "lon", "lng");
        boolean needsCity = hasParam(parameters, "q") && !notBlank(resolved.get("q")) && !notBlank(resolved.get("city"));
        if (!needsLatitude && !needsLongitude && !needsCity) {
            return;
        }
        String place = placeFrom(userIntent, connectorName);
        if (place == null) {
            return;
        }
        if (needsCity) {
            resolved.put("city", place);
        }
        if (!needsLatitude && !needsLongitude) {
            return;
        }
        Coordinates coordinates = geocode(place);
        if (coordinates == null) {
            return;
        }
        putCoordinate(parameters, resolved, coordinates.latitude(), "latitude", "lat");
        putCoordinate(parameters, resolved, coordinates.longitude(), "longitude", "lon", "lng");
    }

    private void fillCurrentWeather(List<JsonNode> parameters, Map<String, String> resolved, String userIntent) {
        if (userIntent == null || userIntent.isBlank() || notBlank(resolved.get("current"))) {
            return;
        }
        String intent = userIntent.toLowerCase(Locale.ROOT);
        boolean wantsCurrent = intent.contains("current")
                || intent.contains("temperature")
                || intent.contains("погод")
                || intent.contains("температур");
        if (!wantsCurrent) {
            return;
        }
        for (JsonNode parameter : parameters) {
            if (!"current".equals(text(parameter, "name"))) {
                continue;
            }
            if (enumContains(parameter, "temperature_2m")) {
                resolved.put("current", "temperature_2m");
            }
            return;
        }
    }

    private void fillFromLlm(
            List<JsonNode> parameters,
            Set<String> authNames,
            Map<String, String> resolved,
            String userIntent,
            String connectorName) {
        if (llmClient == null || !llmClient.enabled()) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (JsonNode parameter : parameters) {
            String name = text(parameter, "name");
            if (name == null || authNames.contains(name) || !parameter.path("required").asBoolean(false)) {
                continue;
            }
            if (!notBlank(resolved.get(name)) && !("q".equals(name) && notBlank(resolved.get("city")))) {
                missing.add(name);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        try {
            String raw = llmClient.complete(
                    LlmRole.FAST,
                    """
                    Extract required API parameter values only when they are present in the context.
                    The intent and connector name may be in any language. Interpret them in the language of the parameter names.
                    Return a JSON object. Omit any parameter whose value is not stated or clearly implied by the context.
                    Do not invent cities, coordinates, symbols, or identifiers.
                    """,
                    "context:\nintent: " + nullToEmpty(userIntent)
                            + "\nconnectorName: " + nullToEmpty(connectorName)
                            + "\nalreadyResolved: " + resolved
                            + "\nmissingRequired: " + missing);
            JsonNode parsed = jsonMapper.readTree(stripFence(raw));
            if (parsed == null || !parsed.isObject()) {
                return;
            }
            for (String name : missing) {
                String value = text(parsed, name);
                if (value != null) {
                    resolved.put(name, value);
                }
            }
        } catch (Exception ignored) {
            // Context extraction is best-effort; unanswered required params are asked next.
        }
    }

    private Coordinates geocode(String place) {
        try {
            String language = CYRILLIC.matcher(place).find() ? "ru" : "en";
            String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + URLEncoder.encode(place, StandardCharsets.UTF_8)
                    + "&count=1&language=" + language + "&format=json";
            JsonNode root = jsonMapper.readTree(urlFetcher.fetchText(url));
            JsonNode first = root.path("results").path(0);
            if (!first.path("latitude").isNumber() || !first.path("longitude").isNumber()) {
                return null;
            }
            return new Coordinates(first.path("latitude").asText(), first.path("longitude").asText());
        } catch (Exception e) {
            return null;
        }
    }

    private static String placeFrom(String userIntent, String connectorName) {
        String fromIntent = placeMatch(userIntent);
        if (fromIntent != null) {
            return fromIntent;
        }
        return leftoverPlace(connectorName);
    }

    private static String placeMatch(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = PLACE.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String place = matcher.group(1).trim();
        place = place.replaceAll("(?iu)\\s+(every|each|каждые|каждые)\\b.*$", "").trim();
        return place.isBlank() || STOPWORDS.contains(place.toLowerCase(Locale.ROOT)) ? null : place;
    }

    private static String leftoverPlace(String connectorName) {
        if (connectorName == null || connectorName.isBlank()) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String token : connectorName.split("[^\\p{L}\\p{N}]+")) {
            if (token.isBlank() || token.length() < 2) {
                continue;
            }
            if (STOPWORDS.contains(token.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (TICKER.matcher(token).matches() && token.equals(token.toUpperCase(Locale.ROOT))) {
                continue;
            }
            kept.add(token);
        }
        if (kept.isEmpty()) {
            return null;
        }
        return String.join(" ", kept);
    }

    private static String firstTicker(String context) {
        if (context == null) {
            return null;
        }
        Matcher matcher = TICKER.matcher(context);
        while (matcher.find()) {
            String token = matcher.group();
            if (!STOPWORDS.contains(token.toLowerCase(Locale.ROOT))) {
                return token;
            }
        }
        return null;
    }

    private static boolean missingCoordinate(
            List<JsonNode> parameters,
            Set<String> authNames,
            Map<String, String> resolved,
            String... names) {
        for (String name : names) {
            if (hasParam(parameters, name) && !authNames.contains(name) && !notBlank(resolved.get(name))) {
                return true;
            }
        }
        return false;
    }

    private static void putCoordinate(
            List<JsonNode> parameters,
            Map<String, String> resolved,
            String value,
            String... names) {
        for (String name : names) {
            if (hasParam(parameters, name) && !notBlank(resolved.get(name))) {
                resolved.put(name, value);
            }
        }
    }

    private static boolean hasParam(List<JsonNode> parameters, String name) {
        for (JsonNode parameter : parameters) {
            if (name.equals(text(parameter, "name"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean enumContains(JsonNode parameter, String value) {
        JsonNode schema = parameter.path("schema");
        if (containsEnum(schema.path("enum"), value) || containsEnum(schema.path("items").path("enum"), value)) {
            return true;
        }
        return containsEnum(parameter.path("enum"), value);
    }

    private static boolean containsEnum(JsonNode values, String value) {
        if (values == null || !values.isArray()) {
            return false;
        }
        for (JsonNode item : values) {
            if (value.equals(item.asText())) {
                return true;
            }
        }
        return false;
    }

    private static List<JsonNode> parameters(JsonNode operation) {
        List<JsonNode> parameters = new ArrayList<>();
        JsonNode array = operation.path("parameters");
        if (array.isArray()) {
            array.forEach(parameters::add);
        }
        return parameters;
    }

    private static Set<String> authParamNames(JsonNode apiModel) {
        Set<String> names = new LinkedHashSet<>();
        JsonNode schemes = apiModel == null ? null : apiModel.path("authSchemes");
        if (schemes != null && schemes.isArray()) {
            for (JsonNode scheme : schemes) {
                String name = text(scheme, "name");
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static String assignment(String context, String name) {
        if (context == null || context.isBlank()) {
            return null;
        }
        Matcher matcher = ASSIGNMENT.matcher(context);
        while (matcher.find()) {
            if (name.equalsIgnoreCase(matcher.group(1))) {
                return unquote(matcher.group(2));
            }
        }
        return null;
    }

    private static String unquote(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2
                && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed.replaceAll("[.,;:]+$", "");
    }

    private static String firstGroup(Pattern pattern, String context) {
        if (context == null) {
            return null;
        }
        Matcher matcher = pattern.matcher(context);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String joinContext(String userIntent, String connectorName) {
        return nullToEmpty(userIntent) + "\n" + nullToEmpty(connectorName);
    }

    private static String stripFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int newline = text.indexOf('\n');
            int end = text.lastIndexOf("```");
            if (newline > 0 && end > newline) {
                return text.substring(newline + 1, end).trim();
            }
        }
        return text;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String firstNonBlank(String first, String second) {
        return notBlank(first) ? first.trim() : (notBlank(second) ? second.trim() : null);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record Coordinates(String latitude, String longitude) {
    }
}
