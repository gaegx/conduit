package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "platform-api.redis.fact-consumer.enabled=false")
@Testcontainers
class ConnectorIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PG::getJdbcUrl);
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
    }

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void createListAndGetConnectorWithReadyManifest() throws Exception {
        String jwt = login();
        JsonNode manifest = sampleManifest();

        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo",
                "manifest", manifest));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().get("id").asText()).isNotBlank();
        assertThat(created.getBody().get("name").asText()).isEqualTo("echo");
        assertThat(created.getBody().get("versionNumber").asInt()).isEqualTo(1);
        assertThat(created.getBody().get("status").asText()).isEqualTo("CREATED");
        assertThat(created.getBody().get("manifest")).isEqualTo(manifest);
        assertThat(created.getBody().get("contentDigest").asText()).startsWith("sha256:");
        assertThat(created.getBody().get("artifactUri").asText()).isNotBlank();
        assertThat(created.getBody().get("packageKind").asText()).isEqualTo("MANIFEST");

        ResponseEntity<JsonNode> list = getAuth(jwt, "/api/connectors");
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody()).isNotNull();
        assertThat(list.getBody()).isNotEmpty();
        assertThat(list.getBody().get(0).get("id").asText()).isEqualTo(created.getBody().get("id").asText());

        ResponseEntity<JsonNode> fetched = getAuth(jwt, "/api/connectors/" + created.getBody().get("id").asText());
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isEqualTo(created.getBody());
    }

    @Test
    void rejectsUnsupportedManifestTransport() throws Exception {
        String jwt = login();
        ObjectNode manifest = sampleManifest().deepCopy();
        manifest.put("transport", "ftp");

        ResponseEntity<JsonNode> response = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo",
                "manifest", manifest));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void createConnectorFromManifestYaml() throws Exception {
        String jwt = login();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo-yaml",
                "manifestYaml", yaml));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().get("name").asText()).isEqualTo("echo-yaml");
        assertThat(created.getBody().get("manifest").path("apiVersion").asText())
                .isEqualTo("connector.diploma/v1");
        assertThat(created.getBody().get("manifest").path("spec").path("transport").asText())
                .isEqualTo("http");
    }

    @Test
    void saveManifestCreatesNextVersionWithoutStartingPipeline() throws Exception {
        String jwt = login();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo-yaml",
                "manifestYaml", yaml));
        String connectorId = created.getBody().get("id").asText();
        String edited = yaml.replace("interval: 5s", "interval: 15s");

        ResponseEntity<JsonNode> saved = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", edited));

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody()).isNotNull();
        assertThat(saved.getBody().get("versionNumber").asInt()).isEqualTo(2);
        assertThat(saved.getBody().get("contentDigest").asText())
                .isNotEqualTo(created.getBody().get("contentDigest").asText());
        assertThat(saved.getBody().get("manifest").path("spec").path("polling").path("interval").asText())
                .isEqualTo("15s");
        assertThat(saved.getBody().get("packageKind").asText()).isEqualTo("MANIFEST");

        ResponseEntity<JsonNode> pipeline = getAuth(jwt, "/api/connectors/" + connectorId + "/pipeline");
        assertThat(pipeline.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void saveSameManifestDoesNotCreateAnotherVersion() throws Exception {
        String jwt = login();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo-yaml",
                "manifestYaml", yaml));
        String connectorId = created.getBody().get("id").asText();
        String stored = created.getBody().path("manifestYaml").asText(yaml);

        ResponseEntity<JsonNode> saved = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", stored));

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody().get("versionNumber").asInt()).isEqualTo(1);
        ResponseEntity<JsonNode> versions = getAuth(jwt, "/api/connectors/" + connectorId + "/versions");
        assertThat(versions.getBody()).hasSize(1);
    }

    @Test
    void saveManifestRejectsInvalidYamlAndChangedId() throws Exception {
        String jwt = login();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo-yaml",
                "manifestYaml", yaml));
        String connectorId = created.getBody().get("id").asText();

        ResponseEntity<JsonNode> invalid = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", ":::"));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<JsonNode> changedId = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", yaml.replace("id: echo-rest", "id: other-rest")));
        assertThat(changedId.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<JsonNode> versions = getAuth(jwt, "/api/connectors/" + connectorId + "/versions");
        assertThat(versions.getBody()).hasSize(1);
    }

    @Test
    void saveManifestCopiesParamsHintsFromPreviousVersion() throws Exception {
        String jwt = login();
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "weather",
                "researchInput", Map.of(
                        "docsText", "GET /forecast returns temperature",
                        "userIntent", "current temperature",
                        "paramsHints", Map.of("city", "Moscow"))));
        String connectorId = created.getBody().get("id").asText();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("id: echo-rest", "id: research-draft");

        ResponseEntity<JsonNode> saved = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", yaml));

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody().get("versionNumber").asInt()).isEqualTo(2);
        String hints = jdbcTemplate.queryForObject(
                """
                        SELECT research_input_json->'paramsHints'->>'city'
                        FROM connector_versions
                        WHERE connector_id = ?::uuid
                        ORDER BY version_number DESC
                        LIMIT 1
                        """,
                String.class,
                connectorId);
        assertThat(hints).isEqualTo("Moscow");
    }

    @Test
    void docsTextDoesNotRequireUserIntent() {
        String jwt = login();
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "docs-only",
                "researchInput", Map.of(
                        "docsText", "GET /stations returns free bikes")));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().get("packageKind").asText()).isEqualTo("RESEARCH_DRAFT");

        ResponseEntity<JsonNode> rejected = postAuth(jwt, "/api/connectors", Map.of(
                "name", "openapi-without-goal",
                "researchInput", Map.of(
                        "openapiInline", "openapi: 3.0.0")));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listsConnectorVersionsNewestFirst() throws Exception {
        String jwt = login();
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo",
                "manifest", sampleManifest()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        String connectorId = created.getBody().get("id").asText();

        ResponseEntity<JsonNode> versions = getAuth(jwt, "/api/connectors/" + connectorId + "/versions");

        assertThat(versions.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versions.getBody()).isNotNull();
        assertThat(versions.getBody()).hasSize(1);
        assertThat(versions.getBody().get(0).get("versionNumber").asInt()).isEqualTo(1);
        assertThat(versions.getBody().get(0).get("packageKind").asText()).isEqualTo("MANIFEST");
        assertThat(versions.getBody().get(0).get("contentDigest").asText()).startsWith("sha256:");
    }

    private JsonNode sampleManifest() throws Exception {
        ClassPathResource resource = new ClassPathResource("manifests/echo-rest.json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(json);
    }

    private String login() {
        ResponseEntity<LoginResponse> response = rest.postForEntity(
                "http://localhost:" + port + "/api/auth/login",
                Map.of("username", "admin", "password", "admin"),
                LoginResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody().accessToken();
    }

    private ResponseEntity<JsonNode> postAuth(String jwt, String path, Object body) {
        return rest.exchange(
                "http://localhost:" + port + path,
                HttpMethod.POST,
                new HttpEntity<>(body, authHeaders(jwt)),
                JsonNode.class);
    }

    private ResponseEntity<JsonNode> getAuth(String jwt, String path) {
        return rest.exchange(
                "http://localhost:" + port + path,
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(jwt)),
                JsonNode.class);
    }

    private HttpHeaders authHeaders(String jwt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        return headers;
    }

    record LoginResponse(String accessToken) {
    }
}
