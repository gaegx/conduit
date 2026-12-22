package com.diploma.platform.sandboxruntime.docker;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.diploma.platform.sandboxruntime.secret.CommandSecretDecryptor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.command.WaitContainerResultCallback;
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

    public static final String LABEL_CONNECTOR_ID = "diploma.connectorId";
    public static final String LABEL_EXECUTION_ID = "diploma.executionId";
    public static final String LABEL_VERSION_ID = "diploma.versionId";
    public static final String LABEL_MODE = "diploma.mode";
    public static final String LABEL_CONTENT_DIGEST = "diploma.contentDigest";
    public static final String LABEL_ARTIFACT_URI = "diploma.artifactUri";

    private static final long CPU_PERIOD_MICROS = 100_000L;

    private final DockerClient dockerClient;
    private final ObjectMapper objectMapper;
    private final String image;
    private final long memoryBytes;
    private final long cpuQuotaMicros;
    private final long sandboxDurationSec;
    private final CommandSecretDecryptor secretDecryptor;

    @Autowired
    public DockerSandboxExecutor(
            ObjectMapper objectMapper,
            CommandSecretDecryptor secretDecryptor,
            @Value("${sandbox-runtime.docker.image:diploma/connector-runner:local}") String image,
            @Value("${sandbox-runtime.docker.memory-bytes:536870912}") long memoryBytes,
            @Value("${sandbox-runtime.docker.cpu-quota:50000}") long cpuQuotaMicros,
            @Value("${sandbox-runtime.docker.sandbox-duration-sec:20}") long sandboxDurationSec) {
        this(
                createDockerClient(),
                objectMapper,
                image,
                memoryBytes,
                cpuQuotaMicros,
                sandboxDurationSec,
                secretDecryptor);
    }

    DockerSandboxExecutor(
            DockerClient dockerClient,
            ObjectMapper objectMapper,
            String image,
            long memoryBytes,
            long cpuQuotaMicros,
            long sandboxDurationSec) {
        this(
                dockerClient,
                objectMapper,
                image,
                memoryBytes,
                cpuQuotaMicros,
                sandboxDurationSec,
                new CommandSecretDecryptor(
                        "",
                        "platform-api-dev-secret-32-bytes-minimum",
                        objectMapper));
    }

    DockerSandboxExecutor(
            DockerClient dockerClient,
            ObjectMapper objectMapper,
            String image,
            long memoryBytes,
            long cpuQuotaMicros,
            long sandboxDurationSec,
            CommandSecretDecryptor secretDecryptor) {
        this.dockerClient = dockerClient;
        this.objectMapper = objectMapper;
        this.image = image;
        this.memoryBytes = memoryBytes;
        this.cpuQuotaMicros = cpuQuotaMicros;
        this.sandboxDurationSec = sandboxDurationSec;
        this.secretDecryptor = secretDecryptor;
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
                .withLabels(labelsFor(spec))
                .withEnv(buildEnv(spec))
                .withHostConfig(hostConfig)
                .exec();

        dockerClient.startContainerCmd(container.getId()).exec();
        return container.getId();
    }

    @Override
    public void stop(String instanceId) {
        try {
            dockerClient.stopContainerCmd(instanceId).withTimeout(5).exec();
        } catch (NotFoundException ignored) {
            // already gone
        } catch (NotModifiedException ignored) {
            // Docker 304: container already stopped
        } catch (RuntimeException stopError) {
            try {
                var inspect = dockerClient.inspectContainerCmd(instanceId).exec();
                Boolean running = inspect.getState() == null ? null : inspect.getState().getRunning();
                if (!Boolean.FALSE.equals(running)) {
                    throw stopError;
                }
            } catch (NotFoundException ignored) {
                return;
            }
        }
        try {
            dockerClient.removeContainerCmd(instanceId).withForce(true).exec();
        } catch (NotFoundException ignored) {
            // already gone
        }
    }

    @Override
    public int waitForExit(String instanceId, Duration timeout) {
        WaitContainerResultCallback callback = new WaitContainerResultCallback();
        dockerClient.waitContainerCmd(instanceId).exec(callback);
        try {
            Integer status = callback.awaitStatusCode(Math.max(1L, timeout.toSeconds()), TimeUnit.SECONDS);
            if (status == null) {
                throw new IllegalStateException("Timed out waiting for container " + instanceId);
            }
            return status;
        } catch (RuntimeException e) {
            throw new IllegalStateException("Failed waiting for container " + instanceId + ": " + e.getMessage(), e);
        }
    }

    @Override
    public String readLogs(String instanceId) {
        StringBuilder logs = new StringBuilder();
        try {
            dockerClient.logContainerCmd(instanceId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withFollowStream(false)
                    .withTailAll()
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            if (frame != null && frame.getPayload() != null) {
                                logs.append(new String(frame.getPayload(), StandardCharsets.UTF_8));
                            }
                        }
                    })
                    .awaitCompletion(30, TimeUnit.SECONDS);
            return logs.toString();
        } catch (NotFoundException ignored) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading logs for " + instanceId, e);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Failed reading logs for container " + instanceId + ": " + e.getMessage(), e);
        }
    }

    public List<ManagedContainer> listManagedContainers() {
        List<Container> containers = dockerClient.listContainersCmd()
                .withShowAll(true)
                .withLabelFilter(List.of(LABEL_CONNECTOR_ID))
                .exec();
        List<ManagedContainer> managed = new ArrayList<>();
        for (Container container : containers) {
            Map<String, String> labels = new LinkedHashMap<>();
            if (container.getLabels() != null) {
                container.getLabels().forEach((key, value) -> {
                    if (key != null && value != null) {
                        labels.put(key, value);
                    }
                });
            }
            managed.add(new ManagedContainer(container.getId(), Map.copyOf(labels)));
        }
        return managed;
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

            Map<String, String> secrets = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
                if (entry.getKey().startsWith("SECRET_") && entry.getValue() != null) {
                    secrets.put(entry.getKey(), entry.getValue());
                }
            }
            JsonNode commandSecrets = secretDecryptor.decryptSecrets(spec.secrets());
            if (commandSecrets != null && commandSecrets.isObject()) {
                commandSecrets.fields().forEachRemaining(entry -> {
                    String ref = entry.getKey();
                    if (ref == null || ref.isBlank() || entry.getValue() == null || entry.getValue().isNull()) {
                        return;
                    }
                    String value = entry.getValue().asText();
                    if (value == null) {
                        return;
                    }
                    String envName = ref.startsWith("SECRET_") ? ref : "SECRET_" + ref;
                    secrets.put(envName, value);
                });
            }
            secrets.forEach((key, value) -> env.add(key + "=" + value));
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

    static Map<String, String> labelsFor(SandboxSpec spec) {
        Map<String, String> labels = new LinkedHashMap<>();
        putLabel(labels, LABEL_CONNECTOR_ID, spec.connectorId());
        putLabel(labels, LABEL_EXECUTION_ID, spec.executionId());
        putLabel(labels, LABEL_VERSION_ID, spec.versionId());
        putLabel(labels, LABEL_MODE, spec.mode());
        putLabel(labels, LABEL_CONTENT_DIGEST, spec.contentDigest());
        putLabel(labels, LABEL_ARTIFACT_URI, spec.artifactUri());
        return labels;
    }

    private static void putLabel(Map<String, String> labels, String key, String value) {
        if (value != null && !value.isBlank()) {
            labels.put(key, value);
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

    public record ManagedContainer(String id, Map<String, String> labels) {
    }
}
