package com.diploma.platform.sandboxruntime.artifact;

import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.stereotype.Component;

/**
 * Resolves the trusted manifest for execution: prefer artifact store + digest over command payload.
 */
@Component
public class TrustedManifestResolver {

    private final ArtifactStore artifactStore;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final ObjectMapper jsonMapper;

    public TrustedManifestResolver(ArtifactStore artifactStore, ObjectMapper jsonMapper) {
        this.artifactStore = artifactStore;
        this.jsonMapper = jsonMapper;
    }

    public JsonNode resolve(JsonNode payloadManifest, String contentDigest, String artifactUri) {
        if (contentDigest == null || contentDigest.isBlank()
                || artifactUri == null || artifactUri.isBlank()
                || artifactUri.startsWith("legacy://")
                || artifactUri.startsWith("pending://")) {
            if (payloadManifest == null || payloadManifest.isNull()) {
                throw new IllegalArgumentException("manifest payload is required when artifact is missing");
            }
            return payloadManifest;
        }

        byte[] bytes = artifactStore.getManifest(artifactUri);
        ContentDigests.verify(contentDigest, bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        try {
            JsonNode tree = text.trim().startsWith("{")
                    ? jsonMapper.readTree(text)
                    : yamlMapper.readTree(text);
            if (tree == null || !tree.isObject()) {
                throw new IllegalArgumentException("Trusted artifact is not a manifest object");
            }
            return tree;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse trusted manifest artifact", e);
        }
    }
}
