package com.diploma.platform.research.artifact;

/**
 * Persists Research pack JSON and returns a resultUri ({@code file://} or {@code s3://}).
 */
public interface ResearchPackStore {

    String putPack(String connectorId, String executionId, byte[] packJson);

    byte[] getPack(String resultUri);
}
