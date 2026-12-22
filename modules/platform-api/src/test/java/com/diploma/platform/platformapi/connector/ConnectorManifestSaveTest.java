package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import com.diploma.platform.platformapi.artifact.ArtifactStore;
import com.diploma.platform.platformapi.artifact.ContentDigests;
import com.diploma.platform.platformapi.artifact.ManifestCanonicalizer;
import com.diploma.platform.platformapi.connector.ConnectorRepository.AllocatedVersion;
import com.diploma.platform.platformapi.connector.ConnectorRepository.ConnectorRow;
import com.diploma.platform.platformapi.connector.ConnectorRepository.VersionArtifact;
import com.diploma.platform.platformapi.github.ConnectorGithubGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ConnectorManifestSaveTest {

    @Mock
    private ConnectorRepository repository;

    @Mock
    private ManifestDocumentResolver documentResolver;

    @Mock
    private ArtifactStore artifactStore;

    @Mock
    private ConnectorGithubGateway githubGateway;

    @Mock
    private ConnectorAccess access;

    private final ObjectMapper mapper = new ObjectMapper();
    private final ManifestCanonicalizer canonicalizer = new ManifestCanonicalizer();
    private final ManifestValidator validator = new ManifestValidator();
    private ConnectorService service;

    @BeforeEach
    void setUp() {
        service = new ConnectorService(
                repository,
                documentResolver,
                validator,
                canonicalizer,
                artifactStore,
                githubGateway,
                access);
    }

    @Test
    void saveCreatesNextVersionAndCopiesParamsHints() throws Exception {
        UUID connectorId = UUID.randomUUID();
        UUID previousVersionId = UUID.randomUUID();
        UUID nextVersionId = UUID.randomUUID();
        String yaml = echoYaml("5s");
        String edited = echoYaml("15s");
        ObjectNode previousInput = mapper.createObjectNode();
        previousInput.putObject("paramsHints").put("message", "hello");

        when(repository.findLatestArtifact(connectorId)).thenReturn(Optional.of(artifact(
                previousVersionId, connectorId, 1, yaml)));
        when(repository.findResearchInput(previousVersionId)).thenReturn(Optional.of(previousInput));
        when(repository.allocateManualVersion(eq(connectorId), any(), eq(edited), any(), any()))
                .thenReturn(new AllocatedVersion(connectorId, nextVersionId, 2));
        when(artifactStore.putManifest(connectorId, nextVersionId, edited.getBytes(StandardCharsets.UTF_8)))
                .thenReturn("s3://manifest");
        when(repository.findById(connectorId)).thenReturn(Optional.of(row(connectorId, 2, edited)));

        ConnectorResponse saved = service.saveManifest(connectorId, edited);

        assertThat(saved.versionNumber()).isEqualTo(2);
        ArgumentCaptor<com.fasterxml.jackson.databind.JsonNode> input = ArgumentCaptor.forClass(
                com.fasterxml.jackson.databind.JsonNode.class);
        verify(repository).allocateManualVersion(eq(connectorId), any(), eq(edited), any(), input.capture());
        assertThat(input.getValue().path("manualEdit").asBoolean()).isTrue();
        assertThat(input.getValue().path("paramsHints").path("message").asText()).isEqualTo("hello");
        verify(repository).updateArtifactUri(nextVersionId, "s3://manifest");
    }

    @Test
    void saveSameDigestDoesNotAllocateVersion() throws Exception {
        UUID connectorId = UUID.randomUUID();
        String yaml = echoYaml("5s");
        when(repository.findLatestArtifact(connectorId)).thenReturn(Optional.of(artifact(
                UUID.randomUUID(), connectorId, 1, yaml)));
        when(repository.findById(connectorId)).thenReturn(Optional.of(row(connectorId, 1, yaml)));

        ConnectorResponse saved = service.saveManifest(connectorId, yaml);

        assertThat(saved.versionNumber()).isEqualTo(1);
        verify(repository, never()).allocateManualVersion(any(), any(), any(), any(), any());
    }

    @Test
    void saveRejectsChangedMetadataId() throws Exception {
        UUID connectorId = UUID.randomUUID();
        String yaml = echoYaml("5s");
        when(repository.findLatestArtifact(connectorId)).thenReturn(Optional.of(artifact(
                UUID.randomUUID(), connectorId, 1, yaml)));

        assertThatThrownBy(() -> service.saveManifest(connectorId, yaml.replace("id: echo-rest", "id: other-rest")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(repository, never()).allocateManualVersion(any(), any(), any(), any(), any());
    }

    private VersionArtifact artifact(UUID versionId, UUID connectorId, int version, String yaml) throws Exception {
        return new VersionArtifact(
                versionId,
                connectorId,
                version,
                canonicalizer.parseYaml(yaml),
                yaml,
                ContentDigests.sha256(yaml.getBytes(StandardCharsets.UTF_8)),
                "s3://old",
                "MANIFEST",
                "CREATED");
    }

    private ConnectorRow row(UUID connectorId, int version, String yaml) throws Exception {
        return new ConnectorRow(
                connectorId,
                "echo",
                version,
                canonicalizer.parseYaml(yaml),
                yaml,
                "CREATED",
                ContentDigests.sha256(yaml.getBytes(StandardCharsets.UTF_8)),
                "s3://manifest",
                "MANIFEST");
    }

    private static String echoYaml(String interval) {
        return """
                apiVersion: connector.diploma/v1
                kind: Connector
                metadata:
                  id: echo-rest
                  name: Echo REST
                  version: "1"
                spec:
                  transport: http
                  source:
                    method: POST
                    url: https://postman-echo.com/post
                    body:
                      message: "{{params.message}}"
                  auth:
                    type: none
                  polling:
                    interval: %s
                    timeout: 10s
                  output:
                    topic: connectors.echo
                  map:
                    eventType: ECHO_MESSAGE
                    fields:
                      message: "$.json.message"
                """.formatted(interval);
    }
}
