package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import com.diploma.platform.platformapi.deploy.DeployService;
import com.diploma.platform.platformapi.github.GithubImportRequest;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ConnectorControllerTest {

    @Mock
    private ConnectorService connectorService;

    @Mock
    private DeployService deployService;

    @Mock
    private PipelineStarter pipelineStarter;

    @Mock
    private ConnectorAccess access;

    private ConnectorController controller;

    @BeforeEach
    void setUp() {
        controller = new ConnectorController(connectorService, deployService, pipelineStarter, access);
    }

    @Test
    void saveManifestDoesNotStartPipeline() {
        UUID connectorId = UUID.randomUUID();
        ConnectorResponse saved = sampleConnector(connectorId);
        when(connectorService.saveManifest(connectorId, "apiVersion: connector.diploma/v1")).thenReturn(saved);

        ConnectorResponse response = controller.saveManifest(
                connectorId, new SaveManifestRequest("apiVersion: connector.diploma/v1"));

        assertThat(response).isEqualTo(saved);
        verify(access).requireOwned(connectorId);
        verify(pipelineStarter, never()).start(any());
    }

    @Test
    void importGithubStartsPipelineAndReturnsImportedConnector() {
        UUID connectorId = UUID.randomUUID();
        GithubImportRequest request = new GithubImportRequest("acme", "connectors", "echo/manifest.yaml", "main");
        ConnectorResponse imported = sampleConnector(connectorId);
        when(connectorService.importFromGithub(connectorId, request)).thenReturn(imported);
        when(pipelineStarter.start(connectorId)).thenReturn(UUID.randomUUID());

        ConnectorResponse response = controller.importGithub(connectorId, request);

        assertThat(response).isEqualTo(imported);
        assertThat(response.id()).isEqualTo(connectorId);
        assertThat(response.name()).isEqualTo("echo");
        assertThat(response.versionNumber()).isEqualTo(2);
        assertThat(response.contentDigest()).isEqualTo("sha256:imported");
        verify(pipelineStarter).start(connectorId);
    }

    @Test
    void importGithubDoesNotStartPipelineWhenImportFails() {
        UUID connectorId = UUID.randomUUID();
        GithubImportRequest request = new GithubImportRequest("acme", "connectors", "echo/manifest.yaml", "main");
        when(connectorService.importFromGithub(connectorId, request))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid manifest"));

        assertThatThrownBy(() -> controller.importGithub(connectorId, request))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("invalid manifest");

        verify(pipelineStarter, never()).start(any());
    }

    @Test
    void importGithubSurfacesPipelineStartFailure() {
        UUID connectorId = UUID.randomUUID();
        GithubImportRequest request = new GithubImportRequest("acme", "connectors", "echo/manifest.yaml", "main");
        when(connectorService.importFromGithub(connectorId, request)).thenReturn(sampleConnector(connectorId));
        when(pipelineStarter.start(connectorId))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "pipeline start failed"));

        assertThatThrownBy(() -> controller.importGithub(connectorId, request))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("pipeline start failed");

        verify(connectorService).importFromGithub(connectorId, request);
        verify(pipelineStarter).start(connectorId);
    }

    private static ConnectorResponse sampleConnector(UUID connectorId) {
        return new ConnectorResponse(
                connectorId,
                "echo",
                2,
                "CREATED",
                JsonNodeFactory.instance.objectNode(),
                "sha256:imported",
                "s3://artifacts/echo",
                "MANIFEST",
                "apiVersion: connector.diploma/v1");
    }
}
