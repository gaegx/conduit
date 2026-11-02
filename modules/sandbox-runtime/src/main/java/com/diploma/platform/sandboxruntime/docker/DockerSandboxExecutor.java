package com.diploma.platform.sandboxruntime.docker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private final ObjectMapper objectMapper;
    private final String image;
    private final long memoryBytes;
    private final long cpuQuotaMicros;
    private final long sandboxDurationSec;

    @Autowired
    public DockerSandboxExecutor(
            ObjectMapper objectMapper,
            @Value("${sandbox-runtime.docker.image:diploma/connector-runner:local}") String image,
            @Value("${sandbox-runtime.docker.memory-bytes:536870912}") long memoryBytes,
            @Value("${sandbox-runtime.docker.cpu-quota:50000}") long cpuQuotaMicros,
            @Value("${sandbox-runtime.docker.sandbox-duration-sec:20}") long sandboxDurationSec) {
        this(createDockerClient(), objectMapper, image, memoryBytes, cpuQuotaMicros, sandboxDurationSec);
    }

    DockerSandboxExecutor(
            DockerClient dockerClient,
            ObjectMapper objectMapper,
            String image,
            long memoryBytes,
            long cpuQuotaMicros,
            long sandboxDurationSec) {
        this.dockerClient = dockerClient;
        this.objectMapper = objectMapper;
        this.image = image;
        this.memoryBytes = memoryBytes;
        this.cpuQuotaMicros = cpuQuotaMicros;
        this.sandboxDurationSec = sandboxDurationSec;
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
                .withEnv(buildEnv(spec))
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

    List<String> buildEnv(SandboxSpec spec) {
        try {
            List<String> env = new ArrayList<>();
            env.add("CONNECTOR_ID=" + spec.connectorId());
            env.add("EXECUTION_ID=" + spec.executionId());
            env.add("VERSION_ID=" + spec.versionId());
            env.add("MODE=" + spec.mode());
            env.add("SANDBOX_DURATION_SEC=" + sandboxDurationSec);
            env.add("MANIFEST_JSON=" + objectMapper.writeValueAsString(
                    spec.manifest() == null ? objectMapper.createObjectNode() : spec.manifest()));
            env.add("PARAMS_JSON=" + objectMapper.writeValueAsString(
                    spec.params() == null || spec.params().isNull()
                            ? objectMapper.createObjectNode()
                            : spec.params()));

            for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
                if (entry.getKey().startsWith("SECRET_") && entry.getValue() != null) {
                    env.add(entry.getKey() + "=" + entry.getValue());
                }
            }
            return env;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize connector env", ex);
        }
    }

    private void ensureImage() {
        try {
            dockerClient.inspectImageCmd(image).exec();
        } catch (NotFoundException e) {
            if (image.startsWith("diploma/")) {
                throw new IllegalStateException(
                        "Connector image not found: " + image
                                + ". Build it with: docker compose build connector-runner",
                        e);
            }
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

    public static DockerClient createDockerClient() {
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
