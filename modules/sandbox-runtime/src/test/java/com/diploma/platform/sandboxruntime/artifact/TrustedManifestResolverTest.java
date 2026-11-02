package com.diploma.platform.sandboxruntime.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrustedManifestResolverTest {

    @TempDir
    Path tempDir;

    @Test
    void loadsAndVerifiesArtifactOverPayload() throws Exception {
        Path file = tempDir.resolve("manifest.yaml");
        String yaml = "apiVersion: connector.diploma/v1\nkind: Connector\n";
        Files.writeString(file, yaml);
        String digest = ContentDigests.sha256Utf8(yaml);
        String uri = "file://" + file.toAbsolutePath();

        TrustedManifestResolver resolver = new TrustedManifestResolver(new LocalArtifactStore(), new ObjectMapper());
        var payload = new ObjectMapper().createObjectNode().put("tampered", true);

        var resolved = resolver.resolve(payload, digest, uri);
        assertThat(resolved.path("apiVersion").asText()).isEqualTo("connector.diploma/v1");
    }

    @Test
    void rejectsDigestMismatch() throws Exception {
        Path file = tempDir.resolve("manifest.yaml");
        Files.writeString(file, "apiVersion: x\n");
        TrustedManifestResolver resolver = new TrustedManifestResolver(new LocalArtifactStore(), new ObjectMapper());

        assertThatThrownBy(() -> resolver.resolve(
                new ObjectMapper().createObjectNode(),
                "sha256:" + "a".repeat(64),
                "file://" + file.toAbsolutePath()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("digest mismatch");
    }
}
