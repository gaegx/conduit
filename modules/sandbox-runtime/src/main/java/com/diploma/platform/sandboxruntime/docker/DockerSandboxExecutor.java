package com.diploma.platform.sandboxruntime.docker;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.DockerClientBuilder;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.command.PullImageResultCallback;
import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DockerSandboxExecutor implements SandboxExecutor {

    private static final long CPU_PERIOD_MICROS = 100_000L;

    private final DockerClient dockerClient;
    private final String image;
    private final long memoryBytes;
    private final long cpuQuotaMicros;

    @Autowired
    public DockerSandboxExecutor(
            @Value("${sandbox-runtime.docker.image:busybox:1.36}") String image,
            @Value("${sandbox-runtime.docker.memory-bytes:536870912}") long memoryBytes,
            @Value("${sandbox-runtime.docker.cpu-quota:50000}") long cpuQuotaMicros) {
        this(createDockerClient(), image, memoryBytes, cpuQuotaMicros);
    }

    DockerSandboxExecutor(DockerClient dockerClient, String image, long memoryBytes, long cpuQuotaMicros) {
        this.dockerClient = dockerClient;
        this.image = image;
        this.memoryBytes = memoryBytes;
        this.cpuQuotaMicros = cpuQuotaMicros;
    }

    @Override
    public String start(SandboxSpec spec) {
        ensureImage();

        HostConfig hostConfig = HostConfig.newHostConfig()
                .withMemory(memoryBytes)
                .withCpuPeriod(CPU_PERIOD_MICROS)
                .withCpuQuota(cpuQuotaMicros)
                .withNetworkMode("bridge");

        CreateContainerResponse container = dockerClient.createContainerCmd(image)
                .withLabels(Map.of("diploma.connectorId", spec.connectorId()))
                .withEnv(List.of(
                        "CONNECTOR_ID=" + spec.connectorId(),
                        "EXECUTION_ID=" + spec.executionId(),
                        "VERSION_ID=" + spec.versionId(),
                        "MODE=" + spec.mode()))
                .withCmd("sh", "-c", commandFor(spec))
                .withHostConfig(hostConfig)
                .exec();

        dockerClient.startContainerCmd(container.getId()).exec();
        return container.getId();
    }

    @Override
    public void stop(String instanceId) {
        dockerClient.stopContainerCmd(instanceId).withTimeout(5).exec();
        dockerClient.removeContainerCmd(instanceId).withForce(true).exec();
    }

    private void ensureImage() {
        try {
            dockerClient.inspectImageCmd(image).exec();
        } catch (NotFoundException e) {
            try {
                dockerClient.pullImageCmd(image)
                        .exec(new PullImageResultCallback())
                        .awaitCompletion(2, TimeUnit.MINUTES);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while pulling Docker image " + image, interrupted);
            }
        }
    }

    private String commandFor(SandboxSpec spec) {
        if ("PRODUCTION".equalsIgnoreCase(spec.mode())) {
            return "while true; do echo '{\"status\":\"running\"}'; sleep 10; done";
        }
        return "echo '{\"status\":\"started\"}'; sleep 5; echo '{\"status\":\"progress\"}'; sleep 5; echo '{\"status\":\"finished\"}'";
    }

    static DockerClient createDockerClient() {
        DefaultDockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
        DockerHttpClient httpClient = new ZerodepDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .connectionTimeout(java.time.Duration.ofSeconds(30))
                .responseTimeout(java.time.Duration.ofSeconds(45))
                .build();
        return DockerClientBuilder.getInstance(config)
                .withDockerHttpClient(httpClient)
                .build();
    }
}
