package com.diploma.platform.platformapi.connector;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ParamSupport {

    private static final Pattern RUNTIME_PARAM = Pattern.compile("\\{\\{params\\.([A-Za-z0-9_]+)\\}\\}");
    private static final Pattern OPENAPI_PARAM = Pattern.compile("(?<!\\{)\\{([A-Za-z_][A-Za-z0-9_]*)\\}(?!\\})");
    private static final Pattern SECRET_REF = Pattern.compile("\\{\\{secrets\\.([A-Za-z0-9_.-]+)\\}\\}");
    private static final Pattern CURRENCY = Pattern.compile("\\b[A-Z]{3}\\b");
    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)\\b([A-Za-z_][A-Za-z0-9_]*)\\s*[:=]\\s*(\"[^\"]+\"|'[^']+'|[^\\s,;]+)");
    private static final Set<String> CURRENCY_PARAMS = Set.of("base_code", "currency", "quote_code", "base", "quote");
    private static final List<String> CURRENCY_CHOICES = List.of("USD", "EUR", "GBP", "JPY", "CNY");

    private ParamSupport() {
    }

    static List<String> unresolved(String manifestText, Map<String, String> hints) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (manifestText == null) {
            return List.of();
        }
        Matcher openApi = OPENAPI_PARAM.matcher(manifestText);
        while (openApi.find()) {
            names.add(openApi.group(1));
        }
        Matcher runtime = RUNTIME_PARAM.matcher(manifestText);
        while (runtime.find()) {
            String name = runtime.group(1);
            if (!hasHint(hints, name) || !usableHint(name, hints.get(name).trim())) {
                names.add(name);
            }
        }
        return List.copyOf(names);
    }

    static String rewriteTemplates(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = OPENAPI_PARAM.matcher(text);
        StringBuffer rewritten = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(rewritten, Matcher.quoteReplacement("{{params." + matcher.group(1) + "}}"));
        }
        matcher.appendTail(rewritten);
        return rewritten.toString();
    }

    static Optional<String> resolveFromContext(
            String param,
            String connectorName,
            String userIntent,
            Map<String, String> hints) {
        if (hasHint(hints, param) && usableHint(param, hints.get(param).trim())) {
            return Optional.of(hints.get(param).trim());
        }
        String context = join(connectorName, userIntent);
        String assigned = assignment(context, param);
        if (assigned != null) {
            return Optional.of(assigned);
        }
        if (CURRENCY_PARAMS.contains(param)) {
            return uniqueCurrency(context);
        }
        return Optional.empty();
    }

    static List<String> choices(String param) {
        if (CURRENCY_PARAMS.contains(param)) {
            return CURRENCY_CHOICES;
        }
        return List.of();
    }

    static List<String> secretRefs(String manifestText) {
        LinkedHashSet<String> refs = new LinkedHashSet<>();
        if (manifestText == null) {
            return List.of();
        }
        Matcher matcher = SECRET_REF.matcher(manifestText);
        while (matcher.find()) {
            refs.add(matcher.group(1));
        }
        return List.copyOf(refs);
    }

    static boolean coordinateParam(String param) {
        return "latitude".equals(param) || "longitude".equals(param) || "lat".equals(param)
                || "lon".equals(param) || "lng".equals(param);
    }

    static boolean numeric(String value) {
        if (value == null) {
            return false;
        }
        try {
            Double.parseDouble(value.trim());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    static String placeFrom(String connectorName, String userIntent) {
        String fromIntent = placeMatch(userIntent);
        if (fromIntent != null) {
            return fromIntent;
        }
        return leftoverPlace(connectorName);
    }

    private static Optional<String> uniqueCurrency(String context) {
        if (context == null || context.isBlank()) {
            return Optional.empty();
        }
        LinkedHashSet<String> found = new LinkedHashSet<>();
        Matcher matcher = CURRENCY.matcher(context);
        while (matcher.find()) {
            found.add(matcher.group());
        }
        if (found.size() == 1) {
            return Optional.of(found.iterator().next());
        }
        return Optional.empty();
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

    private static String placeMatch(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = Pattern.compile("(?iu)\\b(?:for|in|near|в|для|город)\\s+([\\p{L}][\\p{L}\\- ]{1,40})")
                .matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String place = matcher.group(1).trim();
        return place.isBlank() ? null : place;
    }

    private static String leftoverPlace(String connectorName) {
        if (connectorName == null || connectorName.isBlank()) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String token : connectorName.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() < 3) {
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT);
            if (Set.of("open", "meteo", "weather", "current", "forecast", "connector", "live").contains(lower)) {
                continue;
            }
            kept.add(token);
        }
        return kept.isEmpty() ? null : String.join(" ", kept);
    }

    private static boolean usableHint(String param, String value) {
        if (!CURRENCY_PARAMS.contains(param)) {
            return true;
        }
        return value.matches("[A-Za-z]{3}");
    }

    private static boolean hasHint(Map<String, String> hints, String name) {
        return hints != null && hints.get(name) != null && !hints.get(name).isBlank();
    }

    private static String unquote(String value) {
        String trimmed = value.trim();
        if (trimmed.length() >= 2
                && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed.replaceAll("[.,;:]+$", "");
    }

    private static String join(String connectorName, String userIntent) {
        return (connectorName == null ? "" : connectorName) + "\n" + (userIntent == null ? "" : userIntent);
    }
}
