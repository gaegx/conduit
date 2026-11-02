package com.diploma.platform.research.pipeline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class OperationSelector {

    public List<JsonNode> select(JsonNode apiModel, String userIntent) {
        return select(apiModel, userIntent, null, null).selected();
    }

    public OperationSelection select(
            JsonNode apiModel,
            String userIntent,
            String transportHint,
            String selectedOperationId) {
        JsonNode operations = apiModel.path("operations");
        if (!operations.isArray() || operations.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ApiModel has no operations");
        }

        if (notBlank(selectedOperationId)) {
            for (JsonNode op : operations) {
                if (selectedOperationId.equals(text(op, "id"))) {
                    return new OperationSelection(List.of(op), false, List.of(selectedOperationId));
                }
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "selectedOperationId not found in ApiModel: " + selectedOperationId);
        }

        String transport = transportHint == null ? null : transportHint.trim().toLowerCase(Locale.ROOT);
        List<JsonNode> pool = new ArrayList<>();
        for (JsonNode op : operations) {
            String candidate = text(op, "connectorCandidate");
            String opTransport = text(op, "transport");
            if ("websocket".equals(transport)) {
                if ("websocket".equals(candidate) || "websocket".equals(opTransport)) {
                    pool.add(op);
                }
            } else if ("http".equals(transport)) {
                if ("polling".equals(candidate) || candidate == null && !"websocket".equals(opTransport)) {
                    if ("polling".equals(candidate)) {
                        pool.add(op);
                    }
                }
            } else if ("polling".equals(candidate)) {
                pool.add(op);
            } else if ("websocket".equals(candidate)) {
                // keep for ambiguity detection via separate pool if no polling — handled below
            }
        }

        if (pool.isEmpty() && !"websocket".equals(transport)) {
            for (JsonNode op : operations) {
                if ("polling".equals(text(op, "connectorCandidate"))) {
                    pool.add(op);
                }
            }
        }
        if (pool.isEmpty() && ("websocket".equals(transport) || noPolling(operations))) {
            for (JsonNode op : operations) {
                if ("websocket".equals(text(op, "connectorCandidate"))
                        || "websocket".equals(text(op, "transport"))) {
                    pool.add(op);
                }
            }
        }

        if (pool.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "No connector-capable operations found in ApiModel");
        }

        String intent = userIntent == null ? "" : userIntent.toLowerCase(Locale.ROOT);
        if (intent.isBlank()) {
            return new OperationSelection(List.of(pool.getFirst()), false, ids(pool));
        }

        List<Scored> scored = new ArrayList<>();
        for (JsonNode op : pool) {
            scored.add(new Scored(op, score(op, intent)));
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed());

        int top = scored.getFirst().score();
        if (top <= 0) {
            return new OperationSelection(List.of(pool.getFirst()), false, ids(pool));
        }

        List<JsonNode> tied = new ArrayList<>();
        for (Scored s : scored) {
            if (s.score() == top) {
                tied.add(s.operation());
            }
        }
        if (tied.size() > 1) {
            return new OperationSelection(List.of(tied.getFirst()), true, ids(tied));
        }
        return new OperationSelection(List.of(tied.getFirst()), false, ids(tied));
    }

    private static boolean noPolling(JsonNode operations) {
        for (JsonNode op : operations) {
            if ("polling".equals(text(op, "connectorCandidate"))) {
                return false;
            }
        }
        return true;
    }

    private static List<String> ids(List<JsonNode> ops) {
        List<String> ids = new ArrayList<>();
        for (JsonNode op : ops) {
            String id = text(op, "id");
            if (id != null) {
                ids.add(id);
            }
        }
        return List.copyOf(ids);
    }

    private static int score(JsonNode op, String intent) {
        int score = 0;
        String haystack = (nullToEmpty(text(op, "id")) + " "
                + nullToEmpty(text(op, "summary")) + " "
                + nullToEmpty(text(op, "description")) + " "
                + nullToEmpty(text(op, "path"))).toLowerCase(Locale.ROOT);
        for (String token : intent.split("\\W+")) {
            if (token.length() < 3) {
                continue;
            }
            if (haystack.contains(token)) {
                score++;
            }
        }
        return score;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        return value.asText();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private record Scored(JsonNode operation, int score) {
    }
}
