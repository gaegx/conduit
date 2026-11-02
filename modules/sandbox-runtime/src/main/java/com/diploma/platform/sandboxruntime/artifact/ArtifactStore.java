package com.diploma.platform.sandboxruntime.artifact;

public interface ArtifactStore {
    byte[] getManifest(String artifactUri);
}
