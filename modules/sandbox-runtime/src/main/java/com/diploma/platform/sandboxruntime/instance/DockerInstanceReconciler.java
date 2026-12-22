package com.diploma.platform.sandboxruntime.instance;

import java.util.Map;

import com.diploma.platform.sandboxruntime.artifact.TrustedManifestResolver;
import com.diploma.platform.sandboxruntime.docker.DockerSandboxExecutor;
import com.diploma.platform.sandboxruntime.docker.DockerSandboxExecutor.ManagedContainer;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.messaging.CommandConsumer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class DockerInstanceReconciler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DockerInstanceReconciler.class);

    private final DockerSandboxExecutor executor;
    private final InstanceRepository instanceRepository;
    private final TrustedManifestResolver manifestResolver;

    public DockerInstanceReconciler(DockerSandboxExecutor executor, InstanceRepository instanceRepository) {
        this(executor, instanceRepository, null);
    }

    @Autowired
    public DockerInstanceReconciler(
            DockerSandboxExecutor executor,
            InstanceRepository instanceRepository,
            TrustedManifestResolver manifestResolver) {
        this.executor = executor;
        this.instanceRepository = instanceRepository;
        this.manifestResolver = manifestResolver;
    }

    @Override
    public void run(ApplicationArguments args) {
        reconcile();
    }

    public void reconcile() {
        try {
            int recovered = 0;
            for (ManagedContainer container : executor.listManagedContainers()) {
                SandboxSpec spec = instanceRepository.loadPersisted(container.id())
                        .orElseGet(() -> specFromLabels(container.labels()));
                if (spec == null) {
                    continue;
                }
                instanceRepository.upsert(container.id(), spec);
                recovered++;
            }
            log.info("Recovered {} connector container instance(s)", recovered);
        } catch (RuntimeException e) {
            log.warn("Skipping Docker instance recovery because Docker is unavailable: {}", e.getMessage());
        }
    }

    private SandboxSpec specFromLabels(Map<String, String> labels) {
        if (labels == null) {
            return null;
        }
        String connectorId = labels.get(DockerSandboxExecutor.LABEL_CONNECTOR_ID);
        if (connectorId == null || connectorId.isBlank()) {
            return null;
        }
        String digest = labels.get(DockerSandboxExecutor.LABEL_CONTENT_DIGEST);
        String artifactUri = labels.get(DockerSandboxExecutor.LABEL_ARTIFACT_URI);
        JsonNode manifest = JsonNodeFactory.instance.objectNode();
        if (manifestResolver != null && digest != null && artifactUri != null) {
            try {
                manifest = manifestResolver.resolve(null, digest, artifactUri);
            } catch (RuntimeException e) {
                log.warn("Recovered container {} without trusted manifest: {}", connectorId, e.getMessage());
            }
        }
        return new SandboxSpec(
                connectorId,
                textOrEmpty(labels, DockerSandboxExecutor.LABEL_EXECUTION_ID),
                textOrEmpty(labels, DockerSandboxExecutor.LABEL_VERSION_ID),
                textOrEmpty(labels, DockerSandboxExecutor.LABEL_MODE),
                manifest,
                JsonNodeFactory.instance.objectNode(),
                CommandConsumer.DEFAULT_TTL,
                digest,
                artifactUri);
    }

    private static String textOrEmpty(Map<String, String> labels, String key) {
        String value = labels.get(key);
        return value == null ? "" : value;
    }
}
