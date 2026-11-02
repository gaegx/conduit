package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

        ObjectMapper objectMapper = new ObjectMapper();
        DockerSandboxExecutor executor = new DockerSandboxExecutor(
                dockerClient,
                objectMapper,
                "busybox:1.36",
                536_870_912L,
                50_000L,
                5L);

        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("id", "probe");

        String instanceId = executor.start(new SandboxSpec(
                "connector-1",
                "execution-1",
                "version-1",
                "SANDBOX",
                manifest,
                objectMapper.createObjectNode(),
                Duration.ofMinutes(30),
                null,
                null));

        try {
            var container = dockerClient.inspectContainerCmd(instanceId).exec();

            assertThat(container.getConfig().getLabels()).containsEntry("diploma.connectorId", "connector-1");
            assertThat(container.getHostConfig().getNetworkMode()).isEqualTo("bridge");
            assertThat(container.getHostConfig().getMemory()).isEqualTo(536_870_912L);
            assertThat(container.getHostConfig().getCpuQuota()).isEqualTo(50_000L);
            assertThat(container.getConfig().getEnv()).anyMatch(v -> v.startsWith("MANIFEST_JSON="));
            assertThat(container.getConfig().getEnv()).anyMatch(v -> v.equals("MODE=SANDBOX"));
        } finally {
            dockerClient.removeContainerCmd(instanceId).withForce(true).exec();
            dockerClient.close();
        }
    }
}
