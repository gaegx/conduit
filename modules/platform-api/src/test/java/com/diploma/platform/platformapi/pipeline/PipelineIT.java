package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "platform-api.redis.fact-consumer.enabled=false")
@Testcontainers
class PipelineIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureContainers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PG::getJdbcUrl);
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void manualManifestSaveSkipsResearchOnNextPipelineStart() throws Exception {
        String jwt = login();
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "weather",
                "researchInput", Map.of(
                        "docsText", "GET /forecast needs latitude",
                        "userIntent", "current temperature")));
        String connectorId = created.getBody().get("id").asText();
        String yaml = new ClassPathResource("manifests/echo-rest.yaml")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("id: echo-rest", "id: research-draft")
                .replace("{{params.message}}", "{{params.latitude}}");

        ResponseEntity<JsonNode> saved = postAuth(jwt, "/api/connectors/" + connectorId + "/manifest", Map.of(
                "manifestYaml", yaml));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> started = postAuth(jwt, "/api/connectors/" + connectorId + "/pipeline/start", Map.of());
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> fetched = getAuth(jwt, "/api/connectors/" + connectorId + "/pipeline");
        assertThat(fetched.getBody().path("stages")).isNotEmpty();
        assertThat(stage(fetched.getBody(), "RESEARCH").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(fetched.getBody().get("currentStage").asText()).isNotEqualTo("RESEARCH");
    }

    @Test
    void startPipelineCreatesStagesWithLocalSuccess() throws Exception {
        String jwt = login();
        String connectorId = createConnector(jwt);

        ResponseEntity<JsonNode> started = postAuth(jwt, "/api/connectors/" + connectorId + "/pipeline/start", Map.of());
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(started.getBody()).isNotNull();
        String executionId = started.getBody().get("executionId").asText();
        assertThat(executionId).isNotBlank();

        ResponseEntity<JsonNode> fetched = getAuth(jwt, "/api/connectors/" + connectorId + "/pipeline");
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isNotNull();

        JsonNode exec = fetched.getBody();
        assertThat(exec.get("executionId").asText()).isEqualTo(executionId);
        assertThat(exec.get("status").asText()).isEqualTo("RUNNING");
        assertThat(stage(exec, "RESEARCH").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "AI_GENERATE").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "VALIDATE").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "AI_REVIEW").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "BUILD").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "SANDBOX").get("status").asText()).isEqualTo("PENDING");
        assertThat(stage(exec, "TEST").get("status").asText()).isEqualTo("PENDING");
    }

    private JsonNode stage(JsonNode exec, String name) {
        for (JsonNode stage : exec.get("stages")) {
            if (stage.get("name").asText().equals(name)) {
                return stage;
            }
        }
        throw new AssertionError("Missing stage " + name);
    }

    private String createConnector(String jwt) throws Exception {
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo",
                "manifest", sampleManifest()));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isNotNull();
        return created.getBody().get("id").asText();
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
