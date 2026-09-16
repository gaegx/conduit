package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;

import org.junit.jupiter.api.Test;

class DockerSandboxExecutorIT {

    @Test
    void startCreatesLabeledLimitedBridgeContainer() throws Exception {
        DockerClient dockerClient = DockerSandboxExecutor.createDockerClient();
        try {
            dockerClient.pingCmd().exec();
        } catch (RuntimeException e) {
            assumeTrue(false, "Docker is not available: " + e.getMessage());
        }

        DockerSandboxExecutor executor = new DockerSandboxExecutor(
                dockerClient,
                "busybox:1.36",
                536_870_912L,
                50_000L);
        String instanceId = executor.start(new SandboxSpec(
                "connector-1",
                "execution-1",
                "version-1",
                "SANDBOX",
                new ObjectMapper().createObjectNode(),
                Duration.ofMinutes(30)));

        try {
            var container = dockerClient.inspectContainerCmd(instanceId).exec();

            assertThat(container.getConfig().getLabels()).containsEntry("diploma.connectorId", "connector-1");
            assertThat(container.getHostConfig().getNetworkMode()).isEqualTo("bridge");
            assertThat(container.getHostConfig().getMemory()).isEqualTo(536_870_912L);
            assertThat(container.getHostConfig().getCpuQuota()).isEqualTo(50_000L);
        } finally {
            dockerClient.removeContainerCmd(instanceId).withForce(true).exec();
            dockerClient.close();
        }
    }
}
