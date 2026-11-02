package com.diploma.platform.platformapi.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalArtifactStoreTest {

    @TempDir
    java.nio.file.Path tempDir;

    @Test
    void putAndGetRoundTripAndDigest() throws Exception {
        ArtifactProperties properties = new ArtifactProperties();
        properties.setLocalRoot(tempDir.toString());
        LocalArtifactStore store = new LocalArtifactStore(properties);

        byte[] bytes = "apiVersion: connector.diploma/v1\n".getBytes(StandardCharsets.UTF_8);
        String digest = ContentDigests.sha256(bytes);
        String uri = store.putManifest(UUID.randomUUID(), UUID.randomUUID(), bytes);

        assertThat(uri).startsWith("file://");
        byte[] loaded = store.getManifest(uri);
        ContentDigests.verify(digest, loaded);
        assertThat(loaded).isEqualTo(bytes);
        assertThat(Files.exists(java.nio.file.Path.of(uri.substring("file://".length())))).isTrue();
    }

    @Test
    void verifyRejectsMismatch() {
        byte[] bytes = "a".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ContentDigests.verify("sha256:deadbeef", bytes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("digest mismatch");
    }
}
