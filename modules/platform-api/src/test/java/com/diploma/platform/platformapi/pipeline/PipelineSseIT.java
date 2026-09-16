package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.messaging.StreamNames;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelineSseIT {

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
        registry.add("platform-api.redis.fact-consumer.enabled", () -> "true");
        registry.add("platform-api.redis.poll-delay-ms", () -> "100");
    }

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    StringRedisTemplate redisTemplate;

    @Test
    void consumesSandboxFactsUpdatesPipelineAndStreamsStageEvents() throws Exception {
        String jwt = login();
        String connectorId = createConnector(jwt);
        String executionId = startPipeline(jwt, connectorId);
        CompletableFuture<List<String>> sse = CompletableFuture.supplyAsync(() -> readSseLines(jwt, executionId));

        publishFact(connectorId, executionId, EventType.SANDBOX_STARTED, payload("instance-1", "started"));
        publishFact(connectorId, executionId, EventType.SANDBOX_PROGRESS, payload("instance-1", "running"));
        publishFact(connectorId, executionId, EventType.SANDBOX_FINISHED, payload("instance-1", "finished"));

        JsonNode exec = waitForExecution(jwt, connectorId, "WAITING_APPROVAL");
        assertThat(stage(exec, "BUILD").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "SANDBOX").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "TEST").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "ANALYZE").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "QUALITY_GATES").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "APPROVAL").get("status").asText()).isEqualTo("WAITING");

        assertThat(String.join("\n", sse.get(10, TimeUnit.SECONDS)))
                .contains("stage.updated")
                .contains("SANDBOX")
                .contains("APPROVAL");
    }

    private void publishFact(String connectorId, String executionId, EventType type, ObjectNode payload) {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                connectorId,
                executionId,
                UUID.randomUUID().toString(),
                PipelineStageName.SANDBOX,
                Instant.now(),
                payload);
        redisTemplate.opsForStream().add(StreamNames.PLATFORM_FACTS, Map.of(
                "type", type.wireValue(),
                "payload", EventEnvelopeJson.toJson(envelope)));
    }

    private ObjectNode payload(String instanceId, String status) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", instanceId);
        payload.put("status", status);
        return payload;
    }

    private JsonNode waitForExecution(String jwt, String connectorId, String status) throws InterruptedException {
        AssertionError last = null;
        for (int i = 0; i < 60; i++) {
            ResponseEntity<JsonNode> fetched = getAuth(jwt, "/api/connectors/" + connectorId + "/pipeline");
            try {
                assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(fetched.getBody()).isNotNull();
                assertThat(fetched.getBody().get("status").asText()).isEqualTo(status);
                return fetched.getBody();
            } catch (AssertionError e) {
                last = e;
                Thread.sleep(100);
            }
        }
        throw last == null ? new AssertionError("Pipeline status did not become " + status) : last;
    }

    private List<String> readSseLines(String jwt, String executionId) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(
                    "http://localhost:" + port + "/api/executions/" + executionId + "/stream").toURL().openConnection();
            connection.setRequestProperty(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
            connection.setRequestProperty(HttpHeaders.ACCEPT, "text/event-stream");
            connection.setReadTimeout(10_000);
            assertThat(connection.getResponseCode()).isEqualTo(HttpStatus.OK.value());

            List<String> lines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                boolean sawStageUpdated = false;
                boolean sawApproval = false;
                while ((line = reader.readLine()) != null) {
                    lines.add(line);
                    sawStageUpdated = sawStageUpdated || line.contains("stage.updated");
                    sawApproval = sawApproval || line.contains("\"name\":\"APPROVAL\"");
                    if (sawStageUpdated && sawApproval && line.isBlank()) {
                        return lines;
                    }
                }
            }
            return lines;
        } catch (Exception e) {
            throw new AssertionError("Failed to read SSE stream", e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private String startPipeline(String jwt, String connectorId) {
        ResponseEntity<JsonNode> started = postAuth(jwt, "/api/connectors/" + connectorId + "/pipeline/start", Map.of());
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(started.getBody()).isNotNull();
        return started.getBody().get("executionId").asText();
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
