package com.diploma.platform.sandboxruntime.artifact;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "local", matchIfMissing = true)
public class LocalArtifactStore implements ArtifactStore {

    @Override
    public byte[] getManifest(String artifactUri) {
        if (artifactUri == null || !artifactUri.startsWith("file://")) {
            throw new IllegalArgumentException("Unsupported artifactUri for local store: " + artifactUri);
        }
        Path file = Path.of(artifactUri.substring("file://".length()));
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalStateException("Artifact not found: " + artifactUri, e);
        }
    }
}
