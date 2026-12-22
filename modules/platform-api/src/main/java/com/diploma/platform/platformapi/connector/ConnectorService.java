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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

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
    private final ConnectorAccess access;

    ConnectorService(
            ConnectorRepository repository,
            ManifestDocumentResolver documentResolver,
            ManifestValidator manifestValidator,
            ManifestCanonicalizer canonicalizer,
            ArtifactStore artifactStore,
            ConnectorGithubGateway githubGateway,
            ConnectorAccess access) {
        this.repository = repository;
        this.documentResolver = documentResolver;
        this.manifestValidator = manifestValidator;
        this.canonicalizer = canonicalizer;
        this.artifactStore = artifactStore;
        this.githubGateway = githubGateway;
        this.access = access;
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
                access.requireUserId(),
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
    ConnectorResponse saveManifest(UUID connectorId, String manifestYaml) {
        access.requireOwned(connectorId);
        if (manifestYaml == null || manifestYaml.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifestYaml is required");
        }
        VersionArtifact latest = repository.findLatestArtifact(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));

        JsonNode manifest = canonicalizer.parseYaml(manifestYaml);
        manifestValidator.validate(manifest);
        String currentId = text(latest.manifest().path("metadata"), "id");
        String nextId = text(manifest.path("metadata"), "id");
        if (currentId == null || nextId == null || !currentId.equals(nextId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "metadata.id must stay " + currentId);
        }

        String canonicalYaml = canonicalizer.canonicalYaml(manifestYaml, manifest);
        byte[] bytes = canonicalYaml.getBytes(StandardCharsets.UTF_8);
        String digest = ContentDigests.sha256(bytes);
        if (digest.equals(latest.contentDigest())) {
            return toResponse(repository.findById(connectorId).orElseThrow());
        }

        ObjectNode researchInput = copiedResearchInput(latest.versionId());
        AllocatedVersion allocated = repository.allocateManualVersion(
                connectorId, manifest, canonicalYaml, digest, researchInput);
        String uri = artifactStore.putManifest(connectorId, allocated.versionId(), bytes);
        repository.updateArtifactUri(allocated.versionId(), uri);
        return toResponse(repository.findById(connectorId).orElseThrow());
    }

    @Transactional
    boolean saveChatManifest(UUID connectorId, JsonNode manifest, java.util.Map<String, String> hints) {
        access.requireOwned(connectorId);
        VersionArtifact latest = repository.findLatestArtifact(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        manifestValidator.validate(manifest);
        String currentId = text(latest.manifest().path("metadata"), "id");
        String nextId = text(manifest.path("metadata"), "id");
        if (currentId == null || nextId == null || !currentId.equals(nextId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "metadata.id must stay " + currentId);
        }
        String canonicalYaml = canonicalizer.canonicalYaml(null, manifest);
        byte[] bytes = canonicalYaml.getBytes(StandardCharsets.UTF_8);
        String digest = ContentDigests.sha256(bytes);
        ObjectNode researchInput = copiedResearchInput(latest.versionId());
        ObjectNode params = researchInput.with("paramsHints");
        hints.forEach((key, value) -> {
            if (key != null && value != null && !value.isBlank()) {
                params.put(key, value.trim());
            }
        });
        if (digest.equals(latest.contentDigest())) {
            repository.updateResearchInput(latest.versionId(), researchInput);
            return false;
        }
        AllocatedVersion allocated = repository.allocateManualVersion(
                connectorId, manifest, canonicalYaml, digest, researchInput);
        String uri = artifactStore.putManifest(connectorId, allocated.versionId(), bytes);
        repository.updateArtifactUri(allocated.versionId(), uri);
        return true;
    }

    private ObjectNode copiedResearchInput(UUID previousVersionId) {
        ObjectNode input = canonicalizerObject();
        input.put("manualEdit", true);
        JsonNode previous = repository.findResearchInput(previousVersionId).orElse(null);
        if (previous != null && previous.path("paramsHints").isObject()) {
            input.set("paramsHints", previous.get("paramsHints").deepCopy());
        } else {
            input.putObject("paramsHints");
        }
        if (previous != null && previous.path("userIntent").isTextual() && !previous.path("userIntent").asText().isBlank()) {
            input.put("userIntent", previous.path("userIntent").asText());
        }
        return input;
    }

    private ObjectNode canonicalizerObject() {
        return new ObjectMapper().createObjectNode();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        return value.asText();
    }

    @Transactional
    GithubExportResponse exportToGithub(UUID connectorId, GithubExportRequest request) {
        access.requireOwned(connectorId);
        VersionArtifact artifact = repository.findLatestArtifact(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        byte[] bytes = loadVerifiedBytes(artifact);
        return githubGateway.exportManifestPackage(
                request, connectorSlug(artifact.manifest()), bytes, artifact.contentDigest());
    }

    @Transactional
    ConnectorResponse importFromGithub(UUID connectorId, GithubImportRequest request) {
        access.requireOwned(connectorId);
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

    public void validateManifest(JsonNode manifest) {
        manifestValidator.validate(manifest);
    }

    VersionArtifact requireArtifact(UUID versionId) {
        return repository.findArtifact(versionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found"));
    }

    public byte[] verifiedManifestBytes(UUID versionId) {
        return loadVerifiedBytes(requireArtifact(versionId));
    }

    public String packageKind(UUID versionId) {
        return requireArtifact(versionId).packageKind();
    }

    public String contentDigest(UUID versionId) {
        return requireArtifact(versionId).contentDigest();
    }

    public String artifactUri(UUID versionId) {
        return requireArtifact(versionId).artifactUri();
    }

    public JsonNode manifestOf(UUID versionId) {
        return requireArtifact(versionId).manifest();
    }

    public String storeGeneratedPackage(UUID connectorId, UUID versionId, byte[] packageBytes, String packageKind) {
        String uri = artifactStore.putNamed(connectorId, versionId, "sdk-package.json", packageBytes);
        repository.updatePackageKind(versionId, packageKind);
        return uri;
    }

    List<ConnectorResponse> findAll() {
        return repository.findAll(access.requireUserId()).stream()
                .map(this::toResponse)
                .toList();
    }

    public String connectorName(UUID id) {
        return repository.findById(id).map(ConnectorRow::name).orElse(null);
    }

    ConnectorResponse findById(UUID id) {
        access.requireOwned(id);
        return repository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
    }

    List<ConnectorVersionResponse> findVersions(UUID connectorId) {
        access.requireOwned(connectorId);
        if (!repository.exists(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found");
        }
        return repository.findVersions(connectorId).stream()
                .map(row -> new ConnectorVersionResponse(
                        row.id(),
                        row.versionNumber(),
                        row.contentDigest(),
                        row.artifactUri(),
                        row.packageKind(),
                        row.status(),
                        row.researchStatus()))
                .toList();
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
        if (!hasText(input, "userIntent") && !hasText(input, "docsText")) {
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
                row.packageKind(),
                row.manifestYaml());
    }
}
