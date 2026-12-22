package com.diploma.platform.platformapi.connector;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ResearchChatSupport {

    private static final Pattern SYMBOL = Pattern.compile("\\b[A-Z0-9]{2,15}(?:USDT|USDC|BTC|ETH|BNB)\\b");
    private static final List<String> SYMBOL_CHOICES = List.of("BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT");
    private static final Set<String> RESEARCH_FIELDS = Set.of(
            "api.baseUrl",
            "wssUrl",
            "credentialsHints.secretRef",
            "pollingIntervalHint",
            "wsChannel",
            "transportHint",
            "selectedOperationId",
            "openapiUrl",
            "userIntent");

    private ResearchChatSupport() {
    }

    static boolean researchField(String field) {
        return field != null && (field.startsWith("paramsHints.") || RESEARCH_FIELDS.contains(field));
    }

    static Optional<String> contextValue(String field, String connectorName, String userIntent) {
        return contextValue(field, connectorName, userIntent, null);
    }

    static Optional<String> contextValue(String field, String connectorName, String userIntent, String docsText) {
        if (field == null || !field.startsWith("paramsHints.")) {
            return Optional.empty();
        }
        String param = field.substring("paramsHints.".length());
        String context = join(userIntent, docsText);
        if ("symbol".equals(param)) {
            return uniqueSymbol(join(connectorName, context));
        }
        return ParamSupport.resolveFromContext(param, connectorName, context, java.util.Map.of());
    }

    static List<String> choices(String field, List<String> options, List<String> suggested) {
        LinkedHashSet<String> choices = new LinkedHashSet<>();
        addAll(choices, options);
        addAll(choices, suggested);
        if ("paramsHints.symbol".equals(field)) {
            choices.addAll(SYMBOL_CHOICES);
        }
        if ("pollingIntervalHint".equals(field)) {
            choices.add("5s");
            choices.add("60s");
            choices.add("5m");
        }
        if (field != null && field.startsWith("paramsHints.")) {
            choices.addAll(ParamSupport.choices(field.substring("paramsHints.".length())));
        }
        return List.copyOf(choices);
    }

    private static Optional<String> uniqueSymbol(String context) {
        if (context == null || context.isBlank()) {
            return Optional.empty();
        }
        LinkedHashSet<String> found = new LinkedHashSet<>();
        Matcher matcher = SYMBOL.matcher(context.toUpperCase(Locale.ROOT));
        while (matcher.find()) {
            found.add(matcher.group());
        }
        if (found.size() == 1) {
            return Optional.of(found.iterator().next());
        }
        return Optional.empty();
    }

    private static void addAll(Set<String> target, List<String> values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                target.add(value.trim());
            }
        }
    }

    private static String join(String connectorName, String userIntent) {
        return (connectorName == null ? "" : connectorName) + "\n" + (userIntent == null ? "" : userIntent);
    }

    static List<String> strings(com.fasterxml.jackson.databind.JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return values;
        }
        node.forEach(item -> {
            if (item != null && item.isTextual() && !item.asText().isBlank()) {
                values.add(item.asText());
            }
        });
        return values;
    }
}
