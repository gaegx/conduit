package com.diploma.platform.platformapi.artifact;

import java.util.UUID;

public interface ArtifactStore {

    /**
     * Persist canonical manifest bytes; returns artifact URI used for later fetch/verify.
     */
    String putManifest(UUID connectorId, UUID versionId, byte[] manifestBytes);

    byte[] getManifest(String artifactUri);

    String putNamed(UUID connectorId, UUID versionId, String fileName, byte[] bytes);
}
