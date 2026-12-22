package com.diploma.platform.research.gap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.diploma.platform.research.GapCode;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.stereotype.Component;

@Component
public class GapDetector {

    public static final double CONFIDENCE_THRESHOLD = 0.7;

    private static final Pattern EVERY_SECONDS = Pattern.compile(
            "every\\s+(\\d+)\\s*(seconds?|secs?|s)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVERY_MINUTES = Pattern.compile(
            "every\\s+(\\d+)\\s*(minutes?|mins?|m)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVERY_SECONDS_RU = Pattern.compile(
            "(?:кажд(?:ые|ую|ый)|раз\\s+в)\\s+(\\d+)\\s*секунд", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern EVERY_MINUTES_RU = Pattern.compile(
            "(?:кажд(?:ые|ую|ый)|раз\\s+в)\\s+(\\d+)\\s*минут", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DURATION = Pattern.compile("^[1-9]\\d*[smh]$");

    public List<DetectedGap> detect(
            JsonNode apiModel,
            String userIntent,
            String transportHint,
            String pollingIntervalHint,
            String selectedOperationId,
            Map<String, String> credentialsHints,
            Map<String, String> paramsHints,
            List<JsonNode> selectedOps,
            boolean operationAmbiguous,
            List<String> ambiguousOperationIds) {
        List<DetectedGap> gaps = new ArrayList<>();

        String baseUrl = text(apiModel.path("api"), "baseUrl");
        if (baseUrl == null || !looksLikeHttpUrl(baseUrl)) {
            gaps.add(new DetectedGap(GapCode.BASE_URL_MISSING, "api.baseUrl missing or invalid"));
        }

        boolean hasPolling = hasCandidate(apiModel, "polling");
        boolean hasWebsocket = hasCandidate(apiModel, "websocket");
        String transport = resolveTransport(transportHint, selectedOps);

        if (hasPolling && hasWebsocket && blank(transportHint)) {
            gaps.add(new DetectedGap(
                    GapCode.TRANSPORT_AMBIGUOUS,
                    "Both HTTP polling and WebSocket candidates present",
                    List.of("http", "websocket")));
        }

        if (!hasPolling && !hasWebsocket && blank(transportHint)) {
            gaps.add(new DetectedGap(GapCode.NO_CONNECTOR_CANDIDATE, "No polling/websocket connectorCandidate"));
        }

        if (operationAmbiguous && blank(selectedOperationId)) {
            gaps.add(new DetectedGap(
                    GapCode.OPERATION_AMBIGUOUS,
                    "Несколько operations подходят под intent — выберите одну",
                    ambiguousOperationIds == null ? List.of() : ambiguousOperationIds));
        }

        if ("websocket".equals(transport) || (!hasPolling && hasWebsocket)) {
            JsonNode op = first(selectedOps);
            String url = op == null ? null : text(op, "url");
            String channel = op == null ? null : text(op, "channel");
            boolean wssBase = baseUrl != null
                    && (baseUrl.startsWith("wss://") || baseUrl.startsWith("ws://"));
            if (blank(url) && blank(channel) && !wssBase) {
                gaps.add(new DetectedGap(GapCode.WSS_URL_MISSING, "WebSocket url/channel missing"));
            } else if (blank(url) && blank(channel)) {
                gaps.add(new DetectedGap(GapCode.WS_CHANNEL, "WebSocket channel unclear"));
            }
        }

        if ("http".equals(transport) || (hasPolling && !hasWebsocket) || "http".equals(transportHint)) {
            if (!hasExplicitInterval(userIntent, pollingIntervalHint)) {
                gaps.add(new DetectedGap(GapCode.POLLING_INTERVAL, "Polling interval not specified in intent/hints"));
            }
        }

        detectAuthGap(apiModel, selectedOps, credentialsHints, gaps);
        detectRequiredParams(apiModel, selectedOps, paramsHints, gaps);

        double confidence = apiModel == null ? 0.0 : apiModel.path("confidence").asDouble(0.0);
        if (gaps.isEmpty() && confidence < CONFIDENCE_THRESHOLD) {
            gaps.add(new DetectedGap(
                    GapCode.LOW_CONFIDENCE,
                    "Confidence " + confidence + " < " + CONFIDENCE_THRESHOLD + "; уточните intent или источник"));
        }

        return List.copyOf(gaps);
    }

    private void detectAuthGap(
            JsonNode apiModel,
            List<JsonNode> selectedOps,
            Map<String, String> credentialsHints,
            List<DetectedGap> gaps) {
        JsonNode op = first(selectedOps);
        if (op == null) {
            return;
        }
        JsonNode authRefs = op.path("auth");
        JsonNode schemes = apiModel.path("authSchemes");
        if (!authRefs.isArray() || authRefs.isEmpty() || !schemes.isArray()) {
            return;
        }
        String schemeId = authRefs.get(0).asText();
        for (JsonNode scheme : schemes) {
            if (!schemeId.equals(text(scheme, "id"))) {
                continue;
            }
            String type = text(scheme, "type");
            if (type == null || "none".equals(type) || "unknown".equals(type)) {
                return;
            }
            Map<String, String> creds = credentialsHints == null ? Map.of() : credentialsHints;
            boolean hasSecretRef = notBlank(creds.get("secretRef")) || notBlank(text(scheme, "secretRefHint"));
            if (!hasSecretRef) {
                gaps.add(new DetectedGap(GapCode.AUTH_SECRET_REF, "Auth requires secretRef"));
            }
            return;
        }
    }

    private static void detectRequiredParams(
            JsonNode apiModel,
            List<JsonNode> selectedOps,
            Map<String, String> paramsHints,
            List<DetectedGap> gaps) {
        JsonNode op = first(selectedOps);
        if (op == null) {
            return;
        }
        Map<String, String> params = paramsHints == null ? Map.of() : paramsHints;
        Set<String> authParamNames = new HashSet<>();
        JsonNode schemes = apiModel == null ? null : apiModel.path("authSchemes");
        if (schemes != null && schemes.isArray()) {
            for (JsonNode scheme : schemes) {
                String authName = text(scheme, "name");
                if (authName != null) {
                    authParamNames.add(authName);
                }
            }
        }
        JsonNode parameters = op.path("parameters");
        if (!parameters.isArray()) {
            return;
        }
        for (JsonNode parameter : parameters) {
            String name = text(parameter, "name");
            if (name == null || name.isBlank() || authParamNames.contains(name)) {
                continue;
            }
            if (!parameter.path("required").asBoolean(false)) {
                continue;
            }
            if (!notBlank(params.get(name)) && !("q".equals(name) && notBlank(params.get("city")))) {
                gaps.add(new DetectedGap(GapCode.REQUIRED_PARAM, name));
            }
        }
    }

    private static boolean hasExplicitInterval(String userIntent, String pollingIntervalHint) {
        if (notBlank(pollingIntervalHint) && DURATION.matcher(pollingIntervalHint.trim()).matches()) {
            return true;
        }
        if (userIntent == null || userIntent.isBlank()) {
            return false;
        }
        return EVERY_SECONDS.matcher(userIntent).find()
                || EVERY_MINUTES.matcher(userIntent).find()
                || EVERY_SECONDS_RU.matcher(userIntent).find()
                || EVERY_MINUTES_RU.matcher(userIntent).find();
    }

    private static String resolveTransport(String transportHint, List<JsonNode> selectedOps) {
        if (notBlank(transportHint)) {
            return transportHint.trim().toLowerCase(Locale.ROOT);
        }
        JsonNode op = first(selectedOps);
        if (op == null) {
            return "http";
        }
        String t = text(op, "transport");
        if (notBlank(t)) {
            return t.toLowerCase(Locale.ROOT);
        }
        String candidate = text(op, "connectorCandidate");
        if ("websocket".equals(candidate)) {
            return "websocket";
        }
        return "http";
    }

    private static boolean hasCandidate(JsonNode apiModel, String candidate) {
        JsonNode operations = apiModel.path("operations");
        if (!operations.isArray()) {
            return false;
        }
        for (JsonNode op : operations) {
            if (candidate.equals(text(op, "connectorCandidate"))) {
                return true;
            }
            if ("websocket".equals(candidate) && "websocket".equals(text(op, "transport"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeHttpUrl(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.startsWith("https://") || v.startsWith("http://") || v.startsWith("wss://") || v.startsWith("ws://");
    }

    private static JsonNode first(List<JsonNode> ops) {
        return ops == null || ops.isEmpty() ? null : ops.getFirst();
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.isMissingNode()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
