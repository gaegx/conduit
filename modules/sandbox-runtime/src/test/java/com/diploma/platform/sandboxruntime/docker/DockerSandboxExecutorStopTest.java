package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.InspectContainerCmd;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.InspectContainerResponse.ContainerState;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.command.StopContainerCmd;
import com.github.dockerjava.api.exception.NotModifiedException;

import org.junit.jupiter.api.Test;

class DockerSandboxExecutorStopTest {

    @Test
    void stopTreatsAlreadyStoppedContainerAsSuccessAndRemovesIt() {
        DockerClient dockerClient = mock(DockerClient.class);
        StopContainerCmd stopCmd = mock(StopContainerCmd.class);
        InspectContainerCmd inspectCmd = mock(InspectContainerCmd.class);
        InspectContainerResponse inspect = mock(InspectContainerResponse.class);
        ContainerState state = mock(ContainerState.class);
        RemoveContainerCmd removeCmd = mock(RemoveContainerCmd.class);

        when(dockerClient.stopContainerCmd("runner-1")).thenReturn(stopCmd);
        when(stopCmd.withTimeout(5)).thenReturn(stopCmd);
        when(stopCmd.exec()).thenThrow(new NotModifiedException("Status 304: "));
        when(dockerClient.inspectContainerCmd("runner-1")).thenReturn(inspectCmd);
        when(inspectCmd.exec()).thenReturn(inspect);
        when(inspect.getState()).thenReturn(state);
        when(state.getRunning()).thenReturn(false);
        when(dockerClient.removeContainerCmd("runner-1")).thenReturn(removeCmd);
        when(removeCmd.withForce(true)).thenReturn(removeCmd);

        DockerSandboxExecutor executor = new DockerSandboxExecutor(
                dockerClient,
                new ObjectMapper(),
                "diploma/connector-runner:local",
                536_870_912L,
                50_000L,
                20L);

        assertThatCode(() -> executor.stop("runner-1")).doesNotThrowAnyException();
        verify(removeCmd).exec();
    }
}
