package com.diploma.platform.platformapi.pipeline;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

import com.diploma.platform.platformapi.artifact.ContentDigests;
import com.diploma.platform.platformapi.connector.ConnectorService;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.ConnectorVersionRef;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

/**
 * Runs AI_GENERATE, VALIDATE, AI_REVIEW, and BUILD before sandbox start.
 */
@Component
public class PipelineStageRunner {

    private static final Set<String> RUNNABLE = Set.of("http", "websocket", "webhook");

    private final PipelineExecutionRepository repository;
    private final ConnectorService connectorService;
    private final ManifestReviewer reviewer;
    private final JavaSdkPackageFactory javaSdkPackageFactory;
    private final PipelineSseHub sseHub;
    private final ObjectMapper objectMapper;

    public PipelineStageRunner(
            PipelineExecutionRepository repository,
            ConnectorService connectorService,
            ManifestReviewer reviewer,
            JavaSdkPackageFactory javaSdkPackageFactory,
            PipelineSseHub sseHub,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.connectorService = connectorService;
        this.reviewer = reviewer;
        this.javaSdkPackageFactory = javaSdkPackageFactory;
        this.sseHub = sseHub;
        this.objectMapper = objectMapper;
    }

    public ConnectorVersionRef run(UUID executionId, ConnectorVersionRef version) {
        OffsetDateTime now = OffsetDateTime.now();
        generate(executionId, version, now);
        validate(executionId, version, now);
        review(executionId, version, now);
        build(executionId, version, now);
        return repository.findVersion(version.versionId()).orElse(version);
    }

    private void generate(UUID executionId, ConnectorVersionRef version, OffsetDateTime now) {
        mark(executionId, "AI_GENERATE", StageStatus.RUNNING, now);
        try {
            byte[] bytes = connectorService.verifiedManifestBytes(version.versionId());
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("contentDigest", connectorService.contentDigest(version.versionId()));
            payload.put("artifactUri", connectorService.artifactUri(version.versionId()));
            payload.put("bytes", bytes.length);
            String requested = requestedPackageKind(version);
            if ("JAVA_SDK".equals(requested)) {
                String yaml = new String(bytes, StandardCharsets.UTF_8);
                String connectorId = version.manifest().path("metadata").path("id").asText("connector");
                JavaSdkPackageFactory.GeneratedPackage generated =
                        javaSdkPackageFactory.generate(connectorId, yaml, objectMapper.createObjectNode());
                String uri = connectorService.storeGeneratedPackage(
                        version.connectorId(), version.versionId(), generated.bytes(), "JAVA_SDK");
                payload.put("packageKind", "JAVA_SDK");
                payload.put("packageDigest", generated.digest());
                payload.put("packageUri", uri);
            } else {
                payload.put("packageKind", "MANIFEST");
            }
            repository.updateStagePayload(executionId, "AI_GENERATE", payload, null);
            mark(executionId, "AI_GENERATE", StageStatus.SUCCESS, OffsetDateTime.now());
        } catch (RuntimeException e) {
            throw new StageExecutionException("AI_GENERATE", message(e), e);
        }
    }

    private void validate(UUID executionId, ConnectorVersionRef version, OffsetDateTime now) {
        mark(executionId, "VALIDATE", StageStatus.RUNNING, now);
        try {
            JsonNode manifest = connectorService.manifestOf(version.versionId());
            connectorService.validateManifest(manifest);
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("valid", true);
            payload.put("transport", manifest.path("spec").path("transport").asText(
                    manifest.path("transport").asText("")));
            repository.updateStagePayload(executionId, "VALIDATE", payload, null);
            mark(executionId, "VALIDATE", StageStatus.SUCCESS, OffsetDateTime.now());
        } catch (RuntimeException e) {
            throw new StageExecutionException("VALIDATE", message(e), e);
        }
    }

    private void review(UUID executionId, ConnectorVersionRef version, OffsetDateTime now) {
        mark(executionId, "AI_REVIEW", StageStatus.RUNNING, now);
        ManifestReviewer.ReviewResult result = reviewer.review(connectorService.manifestOf(version.versionId()));
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("passed", result.passed());
        payload.putPOJO("findings", result.findings());
        repository.updateStagePayload(executionId, "AI_REVIEW", payload, null);
        if (!result.passed()) {
            throw new StageExecutionException("AI_REVIEW", String.join("; ", result.findings()));
        }
        mark(executionId, "AI_REVIEW", StageStatus.SUCCESS, OffsetDateTime.now());
    }

    private void build(UUID executionId, ConnectorVersionRef version, OffsetDateTime now) {
        mark(executionId, "BUILD", StageStatus.RUNNING, now);
        try {
            byte[] bytes = connectorService.verifiedManifestBytes(version.versionId());
            String digest = ContentDigests.sha256(bytes);
            if (!digest.equals(connectorService.contentDigest(version.versionId()))) {
                throw new IllegalStateException("BUILD digest mismatch");
            }
            JsonNode manifest = connectorService.manifestOf(version.versionId());
            String transport = manifest.path("spec").path("transport").asText(manifest.path("transport").asText("http"));
            if (!RUNNABLE.contains(transport)) {
                throw new IllegalStateException("No runner for transport " + transport);
            }
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("contentDigest", digest);
            payload.put("transport", transport);
            payload.put("runnerImage", "diploma/connector-runner:local");
            payload.put("packageKind", connectorService.packageKind(version.versionId()));
            repository.updateStagePayload(executionId, "BUILD", payload, null);
            mark(executionId, "BUILD", StageStatus.SUCCESS, OffsetDateTime.now());
            repository.updateExecution(executionId, "RUNNING", "BUILD", null);
        } catch (RuntimeException e) {
            throw new StageExecutionException("BUILD", message(e), e);
        }
    }

    private String requestedPackageKind(ConnectorVersionRef version) {
        JsonNode input = version.researchInput();
        if (input != null && input.path("packageKind").asText("").equalsIgnoreCase("JAVA_SDK")) {
            return "JAVA_SDK";
        }
        if (input != null && input.path("githubPublish").path("packageKind").asText("").equalsIgnoreCase("JAVA_SDK")) {
            return "JAVA_SDK";
        }
        String stored = connectorService.packageKind(version.versionId());
        return stored == null ? "MANIFEST" : stored;
    }

    private void mark(UUID executionId, String stage, StageStatus status, OffsetDateTime now) {
        repository.updateStageStatus(executionId, stage, status, now, status == StageStatus.RUNNING ? null : now);
        sseHub.emit(executionId, "stage.updated", new PipelineStageResponse(stage, status.name()));
    }

    private static String message(RuntimeException e) {
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName();
    }
}
