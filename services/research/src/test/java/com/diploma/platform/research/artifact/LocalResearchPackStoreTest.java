package com.diploma.platform.research.artifact;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalResearchPackStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void putAndGetRoundTrip() throws Exception {
        ArtifactProperties properties = new ArtifactProperties();
        properties.setLocalRoot(tempDir.toString());
        LocalResearchPackStore store = new LocalResearchPackStore(properties);

        byte[] pack = "{\"status\":\"SUCCESS\"}".getBytes(StandardCharsets.UTF_8);
        String uri = store.putPack("conn-1", "exec-1", pack);

        assertThat(uri).startsWith("file:");
        assertThat(store.getPack(uri)).isEqualTo(pack);
        Path stored = Path.of(URI.create(uri));
        assertThat(Files.exists(stored)).isTrue();
        assertThat(stored.toString().replace('\\', '/')).contains("research/conn-1/exec-1/pack.json");
    }
}
