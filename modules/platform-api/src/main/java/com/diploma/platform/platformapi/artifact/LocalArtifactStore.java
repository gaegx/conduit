package com.diploma.platform.platformapi.artifact;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "local", matchIfMissing = true)
public class LocalArtifactStore implements ArtifactStore {

    private final Path root;

    public LocalArtifactStore(ArtifactProperties properties) {
        this.root = Path.of(properties.getLocalRoot()).toAbsolutePath().normalize();
    }

    @Override
    public String putManifest(UUID connectorId, UUID versionId, byte[] manifestBytes) {
        Path file = filePath(connectorId, versionId);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, manifestBytes);
            return "file://" + file;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to store artifact: " + e.getMessage());
        }
    }

    @Override
    public String putNamed(UUID connectorId, UUID versionId, String fileName, byte[] bytes) {
        Path file = root.resolve("connectors").resolve(connectorId.toString()).resolve(versionId.toString())
                .resolve(fileName);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
            return "file://" + file;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to store artifact: " + e.getMessage());
        }
    }

    @Override
    public byte[] getManifest(String artifactUri) {
        if (artifactUri == null || !artifactUri.startsWith("file://")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported artifactUri for local store");
        }
        Path file = Path.of(artifactUri.substring("file://".length()));
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Artifact not found: " + artifactUri);
        }
    }

    private Path filePath(UUID connectorId, UUID versionId) {
        return root.resolve("connectors").resolve(connectorId.toString()).resolve(versionId.toString())
                .resolve("manifest.yaml");
    }
}
