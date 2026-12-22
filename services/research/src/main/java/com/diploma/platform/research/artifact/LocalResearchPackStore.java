package com.diploma.platform.research.artifact;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "local", matchIfMissing = true)
public class LocalResearchPackStore implements ResearchPackStore {

    private final Path root;

    public LocalResearchPackStore(ArtifactProperties properties) {
        this.root = Path.of(properties.getLocalRoot()).toAbsolutePath().normalize();
    }

    @Override
    public String putPack(String connectorId, String executionId, byte[] packJson) {
        Path file = filePath(connectorId, executionId);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, packJson);
            return file.toUri().toString();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to store research pack: " + e.getMessage(), e);
        }
    }

    @Override
    public byte[] getPack(String resultUri) {
        Path file = resolveLocal(resultUri);
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalArgumentException("Research pack not found: " + resultUri, e);
        }
    }

    private Path filePath(String connectorId, String executionId) {
        return root.resolve("research")
                .resolve(PackKeys.safeId(connectorId))
                .resolve(PackKeys.safeId(executionId))
                .resolve("pack.json")
                .normalize();
    }

    private Path resolveLocal(String resultUri) {
        if (resultUri == null || resultUri.isBlank()) {
            throw new IllegalArgumentException("resultUri is required");
        }
        Path file;
        if (resultUri.startsWith("file:")) {
            file = Path.of(URI.create(resultUri)).toAbsolutePath().normalize();
        } else {
            throw new IllegalArgumentException("Unsupported resultUri for local store");
        }
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("resultUri is outside local artifact root");
        }
        return file;
    }
}
