package com.diploma.platform.sandboxruntime.instance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.diploma.platform.sandboxruntime.docker.DockerSandboxExecutor;
import com.diploma.platform.sandboxruntime.docker.DockerSandboxExecutor.ManagedContainer;
import com.diploma.platform.sandboxruntime.messaging.CommandConsumer;

import org.junit.jupiter.api.Test;

class DockerInstanceReconcilerTest {

    private final DockerSandboxExecutor executor = mock(DockerSandboxExecutor.class);
    private final InstanceRepository repository = new InstanceRepository();
    private final DockerInstanceReconciler reconciler = new DockerInstanceReconciler(executor, repository);

    @Test
    void reconcileMapsContainerLabelsToRecoveredInstances() {
        when(executor.listManagedContainers()).thenReturn(List.of(
                new ManagedContainer(
                        "container-1",
                        Map.of(
                                DockerSandboxExecutor.LABEL_CONNECTOR_ID, "connector-1",
                                DockerSandboxExecutor.LABEL_EXECUTION_ID, "execution-1",
                                DockerSandboxExecutor.LABEL_VERSION_ID, "version-1",
                                DockerSandboxExecutor.LABEL_MODE, "PRODUCTION")),
                new ManagedContainer(
                        "container-2",
                        Map.of(
                                DockerSandboxExecutor.LABEL_CONNECTOR_ID, "connector-2",
                                DockerSandboxExecutor.LABEL_EXECUTION_ID, "execution-2",
                                DockerSandboxExecutor.LABEL_VERSION_ID, "version-2",
                                DockerSandboxExecutor.LABEL_MODE, "SANDBOX"))));

        reconciler.reconcile();

        assertThat(repository.findAllByConnectorId("connector-1"))
                .singleElement()
                .satisfies(instance -> {
                    assertThat(instance.instanceId()).isEqualTo("container-1");
                    assertThat(instance.spec().connectorId()).isEqualTo("connector-1");
                    assertThat(instance.spec().executionId()).isEqualTo("execution-1");
                    assertThat(instance.spec().versionId()).isEqualTo("version-1");
                    assertThat(instance.spec().mode()).isEqualTo("PRODUCTION");
                    assertThat(instance.spec().ttl()).isEqualTo(CommandConsumer.DEFAULT_TTL);
                    assertThat(instance.spec().manifest().isObject()).isTrue();
                    assertThat(instance.spec().params().isObject()).isTrue();
                });
        assertThat(repository.findByConnectorId("connector-2"))
                .isPresent()
                .get()
                .extracting(InstanceRepository.SandboxInstance::instanceId)
                .isEqualTo("container-2");
    }

    @Test
    void reconcileSkipsContainersMissingConnectorId() {
        when(executor.listManagedContainers()).thenReturn(List.of(
                new ManagedContainer("orphan", Map.of(DockerSandboxExecutor.LABEL_MODE, "PRODUCTION"))));

        reconciler.reconcile();

        assertThat(repository.findById("orphan")).isEmpty();
    }

    @Test
    void reconcileRestoresPersistedSecretsInsteadOfEmptyLabelSpec(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
        FileInstanceStateStore store = new FileInstanceStateStore(new com.fasterxml.jackson.databind.ObjectMapper(), tempDir.toString());
        InstanceRepository persisted = new InstanceRepository(store);
        com.fasterxml.jackson.databind.node.ObjectNode secrets =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        secrets.put("API_TOKEN", "enc:v1:ciphertext");
        com.fasterxml.jackson.databind.node.ObjectNode manifest =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        manifest.put("restored", true);
        persisted.save("container-9", new com.diploma.platform.sandboxruntime.docker.SandboxSpec(
                "connector-9",
                "execution-9",
                "version-9",
                "PRODUCTION",
                manifest,
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode(),
                CommandConsumer.DEFAULT_TTL,
                "sha256:abc",
                "s3://connectors/x",
                secrets));

        InstanceRepository restarted = new InstanceRepository(store);
        DockerInstanceReconciler restartedReconciler = new DockerInstanceReconciler(executor, restarted);
        when(executor.listManagedContainers()).thenReturn(List.of(
                new ManagedContainer(
                        "container-9",
                        Map.of(DockerSandboxExecutor.LABEL_CONNECTOR_ID, "connector-9"))));

        restartedReconciler.reconcile();

        assertThat(restarted.findById("container-9"))
                .isPresent()
                .get()
                .satisfies(instance -> {
                    assertThat(instance.spec().secrets().path("API_TOKEN").asText()).isEqualTo("enc:v1:ciphertext");
                    assertThat(instance.spec().manifest().path("restored").asBoolean()).isTrue();
                    assertThat(instance.spec().contentDigest()).isEqualTo("sha256:abc");
                });
    }

    @Test
    void reconcileContinuesWhenDockerIsUnavailable() {
        when(executor.listManagedContainers()).thenThrow(new RuntimeException("docker unavailable"));

        assertThatCode(reconciler::reconcile).doesNotThrowAnyException();
        assertThat(repository.findByConnectorId("connector-1")).isEmpty();
    }
}
