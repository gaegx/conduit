package com.diploma.platform.platformapi.connector;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.artifact.ArtifactStore;
import com.diploma.platform.platformapi.artifact.ContentDigests;
import com.diploma.platform.platformapi.artifact.ManifestCanonicalizer;
import com.diploma.platform.platformapi.connector.ConnectorRepository.AllocatedVersion;
import com.diploma.platform.platformapi.connector.ConnectorRepository.ConnectorRow;
import com.diploma.platform.platformapi.connector.ConnectorRepository.VersionArtifact;
import com.diploma.platform.platformapi.github.ConnectorGithubGateway;
import com.diploma.platform.platformapi.github.GithubExportRequest;
import com.diploma.platform.platformapi.github.GithubExportResponse;
import com.diploma.platform.platformapi.github.GithubImportRequest;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConnectorService {

    private final ConnectorRepository repository;
    private final ManifestDocumentResolver documentResolver;
    private final ManifestValidator manifestValidator;
    private final ManifestCanonicalizer canonicalizer;
    private final ArtifactStore artifactStore;
    private final ConnectorGithubGateway githubGateway;

    ConnectorService(
            ConnectorRepository repository,
            ManifestDocumentResolver documentResolver,
            ManifestValidator manifestValidator,
            ManifestCanonicalizer canonicalizer,
            ArtifactStore artifactStore,
            ConnectorGithubGateway githubGateway) {
        this.repository = repository;
        this.documentResolver = documentResolver;
        this.manifestValidator = manifestValidator;
        this.canonicalizer = canonicalizer;
        this.artifactStore = artifactStore;
        this.githubGateway = githubGateway;
    }

    @Transactional
    ConnectorResponse create(CreateConnectorRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Connector name is required");
        }

        boolean researchPath = request.researchInput() != null
                && !request.researchInput().isNull()
                && request.researchInput().isObject();
        if (researchPath) {
            validateResearchInput(request.researchInput());
        }

        JsonNode manifest = documentResolver.resolve(request);
        manifestValidator.validate(manifest);
        String sourceYaml = researchPath ? null : request.manifestYaml();
        String canonicalYaml = canonicalizer.canonicalYaml(sourceYaml, manifest);
        byte[] bytes = canonicalYaml.getBytes(StandardCharsets.UTF_8);
        String digest = researchPath
                ? "sha256:pending-research"
                : ContentDigests.sha256(bytes);

        AllocatedVersion allocated = repository.allocateCreate(
                request.name().trim(),
                manifest,
                canonicalYaml,
                digest,
                researchPath ? "RESEARCH_DRAFT" : "MANIFEST",
                researchPath ? request.researchInput() : null,
                researchPath ? "PENDING" : "SUCCESS");
        String uri = artifactStore.putManifest(allocated.connectorId(), allocated.versionId(), bytes);
        repository.updateArtifactUri(allocated.versionId(), uri);
        return toResponse(repository.findById(allocated.connectorId()).orElseThrow());
    }

    /**
     * Replaces draft / prior version bytes with Research SUCCESS Manifest (platform SoT).
     */
    @Transactional
    public void applyResearchedManifest(UUID connectorId, UUID versionId, String manifestYaml) {
        if (manifestYaml == null || manifestYaml.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "research.finished SUCCESS requires manifestYaml");
        }
        JsonNode manifest = canonicalizer.parseYaml(manifestYaml);
        manifestValidator.validate(manifest);
        String canonicalYaml = canonicalizer.canonicalYaml(manifestYaml, manifest);
        byte[] bytes = canonicalYaml.getBytes(StandardCharsets.UTF_8);
        String digest = ContentDigests.sha256(bytes);
        String uri = artifactStore.putManifest(connectorId, versionId, bytes);
        repository.replaceVersionManifest(versionId, manifest, canonicalYaml, digest, uri, "MANIFEST");
    }

    @Transactional
    GithubExportResponse exportToGithub(UUID connectorId, GithubExportRequest request) {
        VersionArtifact artifact = repository.findLatestArtifact(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        byte[] bytes = loadVerifiedBytes(artifact);
        return githubGateway.exportManifestPackage(
                request, connectorSlug(artifact.manifest()), bytes, artifact.contentDigest());
    }

    @Transactional
    ConnectorResponse importFromGithub(UUID connectorId, GithubImportRequest request) {
        if (!repository.exists(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found");
        }
        String yaml = githubGateway.readManifestYaml(request);
        JsonNode manifest = canonicalizer.parseYaml(yaml);
        manifestValidator.validate(manifest);
        String canonicalYaml = canonicalizer.canonicalYaml(yaml, manifest);
        byte[] bytes = canonicalYaml.getBytes(StandardCharsets.UTF_8);
        String digest = ContentDigests.sha256(bytes);

        AllocatedVersion allocated = repository.allocateVersion(
                connectorId, manifest, canonicalYaml, digest, "MANIFEST");
        String uri = artifactStore.putManifest(connectorId, allocated.versionId(), bytes);
        repository.updateArtifactUri(allocated.versionId(), uri);
        return toResponse(repository.findById(connectorId).orElseThrow());
    }

    List<ConnectorResponse> findAll() {
        return repository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    ConnectorResponse findById(UUID id) {
        return repository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
    }

    private void validateResearchInput(JsonNode input) {
        boolean hasSource = hasText(input, "openapiInline")
                || hasText(input, "openapiUrl")
                || hasText(input, "docsText")
                || hasText(input, "sourceUrl")
                || (input.has("githubSource") && input.get("githubSource").isObject());
        if (!hasSource) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "researchInput requires openapiInline, openapiUrl, docsText, sourceUrl, or githubSource");
        }
        if (!hasText(input, "userIntent")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "researchInput.userIntent is required");
        }
    }

    private static boolean hasText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.asText().isBlank();
    }

    private byte[] loadVerifiedBytes(VersionArtifact artifact) {
        if (artifact.contentDigest() != null && artifact.contentDigest().startsWith("sha256:pending")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Research draft has no verified manifest yet; finish RESEARCH first");
        }
        if (artifact.artifactUri() != null
                && !artifact.artifactUri().startsWith("legacy://")
                && !artifact.artifactUri().startsWith("pending://")) {
            byte[] bytes = artifactStore.getManifest(artifact.artifactUri());
            ContentDigests.verify(artifact.contentDigest(), bytes);
            return bytes;
        }
        if (artifact.manifestYaml() == null || artifact.manifestYaml().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connector version has no stored artifact");
        }
        byte[] bytes = artifact.manifestYaml().getBytes(StandardCharsets.UTF_8);
        if (artifact.contentDigest() != null && !artifact.contentDigest().startsWith("sha256:legacy")) {
            ContentDigests.verify(artifact.contentDigest(), bytes);
        }
        return bytes;
    }

    private static String connectorSlug(JsonNode manifest) {
        JsonNode id = manifest.path("metadata").path("id");
        if (id.isTextual() && !id.asText().isBlank()) {
            return id.asText();
        }
        return "connector";
    }

    private ConnectorResponse toResponse(ConnectorRow row) {
        return new ConnectorResponse(
                row.id(),
                row.name(),
                row.versionNumber(),
                row.status(),
                row.manifest(),
                row.contentDigest(),
                row.artifactUri(),
                row.packageKind());
    }
}
