package com.diploma.platform.sandboxruntime.instance;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FileInstanceStateStore implements InstanceStateStore {

    private final Path root;
    private final ObjectMapper objectMapper;

    public FileInstanceStateStore(
            ObjectMapper objectMapper,
            @Value("${sandbox-runtime.instance-state-dir:./data/sandbox-instances}") String root) {
        this.objectMapper = objectMapper;
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    @Override
    public void save(String instanceId, SandboxSpec spec) {
        try {
            Files.createDirectories(root);
            Files.writeString(file(instanceId), objectMapper.writeValueAsString(toJson(spec)));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to persist sandbox instance state for " + instanceId, e);
        }
    }

    @Override
    public Optional<SandboxSpec> load(String instanceId) {
        Path file = file(instanceId);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            JsonNode node = objectMapper.readTree(Files.readString(file));
            return Optional.of(fromJson(node));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read sandbox instance state for " + instanceId, e);
        }
    }

    @Override
    public void delete(String instanceId) {
        try {
            Files.deleteIfExists(file(instanceId));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to delete sandbox instance state for " + instanceId, e);
        }
    }

    private Path file(String instanceId) {
        String safe = instanceId.replaceAll("[^A-Za-z0-9._-]", "_");
        return root.resolve(safe + ".json");
    }

    private ObjectNode toJson(SandboxSpec spec) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("connectorId", spec.connectorId());
        node.put("executionId", spec.executionId());
        node.put("versionId", spec.versionId());
        node.put("mode", spec.mode());
        node.set("manifest", spec.manifest());
        node.set("params", spec.params());
        node.put("ttlSeconds", spec.ttl() == null ? 1800 : spec.ttl().toSeconds());
        if (spec.contentDigest() != null) {
            node.put("contentDigest", spec.contentDigest());
        }
        if (spec.artifactUri() != null) {
            node.put("artifactUri", spec.artifactUri());
        }
        node.set("secrets", spec.secrets());
        return node;
    }

    private SandboxSpec fromJson(JsonNode node) {
        return new SandboxSpec(
                node.path("connectorId").asText(),
                node.path("executionId").asText(""),
                node.path("versionId").asText(""),
                node.path("mode").asText(""),
                node.path("manifest"),
                node.path("params"),
                Duration.ofSeconds(node.path("ttlSeconds").asLong(1800)),
                textOrNull(node, "contentDigest"),
                textOrNull(node, "artifactUri"),
                node.path("secrets"));
    }

    private static String textOrNull(JsonNode node, String field) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? null : value;
    }
}
