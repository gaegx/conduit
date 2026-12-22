package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.ListContainersCmd;
import com.github.dockerjava.api.model.Container;

import org.junit.jupiter.api.Test;

class DockerSandboxExecutorListManagedContainersTest {

    @Test
    void listManagedContainersReturnsLabeledConnectorContainers() {
        DockerClient dockerClient = mock(DockerClient.class);
        ListContainersCmd listCmd = mock(ListContainersCmd.class);
        Container labeled = mock(Container.class);
        when(labeled.getId()).thenReturn("abc123");
        when(labeled.getLabels()).thenReturn(Map.of(
                DockerSandboxExecutor.LABEL_CONNECTOR_ID, "connector-1",
                DockerSandboxExecutor.LABEL_EXECUTION_ID, "execution-1",
                DockerSandboxExecutor.LABEL_VERSION_ID, "version-1",
                DockerSandboxExecutor.LABEL_MODE, "PRODUCTION"));

        when(dockerClient.listContainersCmd()).thenReturn(listCmd);
        when(listCmd.withShowAll(true)).thenReturn(listCmd);
        when(listCmd.withLabelFilter(any(java.util.Collection.class))).thenReturn(listCmd);
        when(listCmd.withLabelFilter(any(java.util.Map.class))).thenReturn(listCmd);
        when(listCmd.exec()).thenReturn(List.of(labeled));

        DockerSandboxExecutor executor = new DockerSandboxExecutor(
                dockerClient,
                new ObjectMapper(),
                "busybox:1.36",
                536_870_912L,
                50_000L,
                5L);

        assertThat(executor.listManagedContainers())
                .singleElement()
                .satisfies(container -> {
                    assertThat(container.id()).isEqualTo("abc123");
                    assertThat(container.labels())
                            .containsEntry(DockerSandboxExecutor.LABEL_CONNECTOR_ID, "connector-1")
                            .containsEntry(DockerSandboxExecutor.LABEL_EXECUTION_ID, "execution-1")
                            .containsEntry(DockerSandboxExecutor.LABEL_VERSION_ID, "version-1")
                            .containsEntry(DockerSandboxExecutor.LABEL_MODE, "PRODUCTION");
                });
    }
}
