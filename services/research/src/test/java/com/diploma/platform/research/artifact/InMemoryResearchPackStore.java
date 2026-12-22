package com.diploma.platform.research.artifact;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryResearchPackStore implements ResearchPackStore {

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

    @Override
    public String putPack(String connectorId, String executionId, byte[] packJson) {
        String uri = "s3://connectors/research/" + connectorId + "/" + executionId + "/pack.json";
        objects.put(uri, packJson);
        return uri;
    }

    @Override
    public byte[] getPack(String resultUri) {
        byte[] bytes = objects.get(resultUri);
        if (bytes == null) {
            throw new IllegalArgumentException("Pack not found: " + resultUri);
        }
        return bytes;
    }
}
