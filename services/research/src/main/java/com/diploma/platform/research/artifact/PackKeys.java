package com.diploma.platform.research.artifact;

final class PackKeys {

    private PackKeys() {
    }

    static String objectKey(String connectorId, String executionId) {
        return "research/" + safeId(connectorId) + "/" + safeId(executionId) + "/pack.json";
    }

    static String safeId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Invalid pack id");
        }
        return id;
    }
}
