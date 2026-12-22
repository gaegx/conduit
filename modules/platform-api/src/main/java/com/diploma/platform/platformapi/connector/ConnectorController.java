package com.diploma.platform.platformapi.connector;

import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.deploy.DeployService;
import com.diploma.platform.platformapi.github.GithubExportRequest;
import com.diploma.platform.platformapi.github.GithubExportResponse;
import com.diploma.platform.platformapi.github.GithubImportRequest;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connectors")
class ConnectorController {

    private final ConnectorService service;
    private final DeployService deployService;
    private final PipelineStarter pipelineStarter;
    private final ConnectorAccess access;

    ConnectorController(
            ConnectorService service,
            DeployService deployService,
            PipelineStarter pipelineStarter,
            ConnectorAccess access) {
        this.service = service;
        this.deployService = deployService;
        this.pipelineStarter = pipelineStarter;
        this.access = access;
    }

    @PostMapping
    ConnectorResponse create(@RequestBody CreateConnectorRequest request) {
        return service.create(request);
    }

    @GetMapping
    List<ConnectorResponse> findAll() {
        return service.findAll();
    }

    @GetMapping("/{id}")
    ConnectorResponse findById(@PathVariable UUID id) {
        return service.findById(id);
    }

    @GetMapping("/{id}/versions")
    List<ConnectorVersionResponse> findVersions(@PathVariable UUID id) {
        return service.findVersions(id);
    }

    @PostMapping("/{id}/manifest")
    ConnectorResponse saveManifest(@PathVariable UUID id, @RequestBody SaveManifestRequest request) {
        access.requireOwned(id);
        return service.saveManifest(id, request == null ? null : request.manifestYaml());
    }

    @PostMapping("/{id}/export/github")
    GithubExportResponse exportGithub(@PathVariable UUID id, @RequestBody GithubExportRequest request) {
        return service.exportToGithub(id, request);
    }

    @PostMapping("/{id}/import/github")
    ConnectorResponse importGithub(@PathVariable UUID id, @RequestBody GithubImportRequest request) {
        ConnectorResponse imported = service.importFromGithub(id, request);
        pipelineStarter.start(id);
        return imported;
    }

    @PostMapping("/{id}/approve")
    void approve(@PathVariable UUID id, @RequestBody ApproveRequest request) {
        access.requireOwned(id);
        deployService.approve(id, request.executionId());
    }

    @PostMapping("/{id}/rollback")
    void rollback(@PathVariable UUID id, @RequestBody RollbackRequest request) {
        access.requireOwned(id);
        deployService.rollback(id, request.versionId());
    }

    @PostMapping("/{id}/stop")
    void stop(@PathVariable UUID id) {
        access.requireOwned(id);
        deployService.stop(id);
    }
}

record ConnectorResponse(
        UUID id,
        String name,
        int versionNumber,
        String status,
        JsonNode manifest,
        String contentDigest,
        String artifactUri,
        String packageKind,
        String manifestYaml) {
}

record SaveManifestRequest(String manifestYaml) {
}

record ConnectorVersionResponse(
        UUID id,
        int versionNumber,
        String contentDigest,
        String artifactUri,
        String packageKind,
        String status,
        String researchStatus) {
}

record ApproveRequest(UUID executionId) {
}

record RollbackRequest(UUID versionId) {
}
