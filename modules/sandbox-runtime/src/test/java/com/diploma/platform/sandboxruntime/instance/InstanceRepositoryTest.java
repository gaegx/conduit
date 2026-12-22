package com.diploma.platform.sandboxruntime.instance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import org.junit.jupiter.api.Test;

class InstanceRepositoryTest {

    @Test
    void upsertHydratesRecoveredInstanceForConnectorLookup() {
        InstanceRepository repository = new InstanceRepository();
        SandboxSpec recovered = recoveredSpec("connector-1");

        repository.upsert("container-abc", recovered);

        assertThat(repository.findById("container-abc"))
                .isPresent()
                .get()
                .extracting(InstanceRepository.SandboxInstance::instanceId)
                .isEqualTo("container-abc");
        assertThat(repository.findByConnectorId("connector-1"))
                .isPresent()
                .get()
                .extracting(instance -> instance.spec().connectorId())
                .isEqualTo("connector-1");
        assertThat(repository.findAllByConnectorId("connector-1"))
                .extracting(InstanceRepository.SandboxInstance::instanceId)
                .containsExactly("container-abc");
    }

    @Test
    void upsertReplacesExistingInstanceAndKeepsFindAfterRecovery() {
        InstanceRepository repository = new InstanceRepository();
        repository.save("container-abc", recoveredSpec("connector-old"));

        repository.upsert("container-abc", recoveredSpec("connector-1"));

        assertThat(repository.findAllByConnectorId("connector-old")).isEmpty();
        assertThat(repository.findAllByConnectorId("connector-1"))
                .extracting(InstanceRepository.SandboxInstance::instanceId)
                .containsExactly("container-abc");
    }

    private static SandboxSpec recoveredSpec(String connectorId) {
        return new SandboxSpec(
                connectorId,
                "execution-1",
                "version-1",
                "PRODUCTION",
                JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode(),
                Duration.ofMinutes(30),
                null,
                null);
    }
}
