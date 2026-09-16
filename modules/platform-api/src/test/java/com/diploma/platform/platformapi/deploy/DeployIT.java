package com.diploma.platform.platformapi.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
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
class DeployIT {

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

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void approvePublishesDeployAndMarksRunningWhenFactArrives() throws Exception {
        String jwt = login();
        String connectorId = createConnector(jwt);
        String executionId = startPipeline(jwt, connectorId);
        publishFact(connectorId, executionId, UUID.randomUUID().toString(), EventType.SANDBOX_FINISHED,
                PipelineStageName.SANDBOX, payload("sandbox-1", "finished"));
        JsonNode waiting = waitForExecution(jwt, connectorId, "WAITING_APPROVAL");
        String versionId = waiting.get("versionId").asText();

        ResponseEntity<JsonNode> approved = postAuth(jwt, "/api/connectors/" + connectorId + "/approve",
                Map.of("executionId", executionId));

        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        EventEnvelope deployCommand = lastCommand(EventType.DEPLOY);
        assertThat(deployCommand.connectorId()).isEqualTo(connectorId);
        assertThat(deployCommand.executionId()).isEqualTo(executionId);
        assertThat(deployCommand.versionId()).isEqualTo(versionId);
        assertThat(deployCommand.stage()).isEqualTo(PipelineStageName.DEPLOY);
        assertThat(deployCommand.payload().get("mode").asText()).isEqualTo("PRODUCTION");

        publishFact(connectorId, executionId, versionId, EventType.DEPLOY_FINISHED, PipelineStageName.DEPLOY,
                payload("prod-1", "running"));

        JsonNode exec = waitForExecution(jwt, connectorId, "SUCCESS");
        assertThat(exec.get("currentStage").asText()).isEqualTo("RUNNING");
        assertThat(stage(exec, "DEPLOY").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(stage(exec, "RUNNING").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(activeDeployments(connectorId, versionId)).isEqualTo(1);
    }

    @Test
    void rollbackPublishesRollbackAndUpdatesDeploymentPointersWhenFactArrives() throws Exception {
        String jwt = login();
        String connectorId = createConnector(jwt);
        String versionId = latestVersionId(connectorId);
        jdbcTemplate.update(
                "INSERT INTO deployments (id, connector_id, version_id, status) VALUES (?, ?::uuid, ?::uuid, 'ACTIVE')",
                UUID.randomUUID(), connectorId, versionId);

        ResponseEntity<JsonNode> rollback = postAuth(jwt, "/api/connectors/" + connectorId + "/rollback",
                Map.of("versionId", versionId));

        assertThat(rollback.getStatusCode()).isEqualTo(HttpStatus.OK);
        EventEnvelope rollbackCommand = lastCommand(EventType.ROLLBACK);
        assertThat(rollbackCommand.connectorId()).isEqualTo(connectorId);
        assertThat(rollbackCommand.versionId()).isEqualTo(versionId);
        assertThat(rollbackCommand.stage()).isEqualTo(PipelineStageName.DEPLOY);

        publishFact(connectorId, UUID.randomUUID().toString(), versionId, EventType.ROLLBACK_FINISHED,
                PipelineStageName.DEPLOY, payload("prod-rollback", "running"));

        waitForActiveDeployment(connectorId, versionId);
        assertThat(activeDeployments(connectorId, versionId)).isEqualTo(1);
    }

    @Test
    void stopPublishesStopCommand() throws Exception {
        String jwt = login();
        String connectorId = createConnector(jwt);

        ResponseEntity<JsonNode> stopped = postAuth(jwt, "/api/connectors/" + connectorId + "/stop", Map.of());

        assertThat(stopped.getStatusCode()).isEqualTo(HttpStatus.OK);
        EventEnvelope stopCommand = lastCommand(EventType.STOP);
        assertThat(stopCommand.connectorId()).isEqualTo(connectorId);
        assertThat(stopCommand.stage()).isEqualTo(PipelineStageName.RUNNING);
    }

    private EventEnvelope lastCommand(EventType type) {
        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream()
                .range(StreamNames.PLATFORM_COMMANDS, Range.unbounded());
        assertThat(records).isNotNull().isNotEmpty();
        return records.reversed().stream()
                .map(record -> EventEnvelopeJson.fromJson((String) record.getValue().get("payload")))
                .filter(envelope -> envelope.type() == type)
                .findFirst()
                .orElseThrow();
    }

    private void publishFact(String connectorId, String executionId, String versionId, EventType type,
            PipelineStageName stage, ObjectNode payload) {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                connectorId,
                executionId,
                versionId,
                stage,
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

    private void waitForActiveDeployment(String connectorId, String versionId) throws InterruptedException {
        AssertionError last = null;
        for (int i = 0; i < 60; i++) {
            try {
                assertThat(activeDeployments(connectorId, versionId)).isEqualTo(1);
                return;
            } catch (AssertionError e) {
                last = e;
                Thread.sleep(100);
            }
        }
        throw last == null ? new AssertionError("Deployment did not become active") : last;
    }

    private int activeDeployments(String connectorId, String versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM deployments WHERE connector_id = ?::uuid AND version_id = ?::uuid AND status = 'ACTIVE'",
                Integer.class,
                connectorId,
                versionId);
    }

    private String latestVersionId(String connectorId) {
        return jdbcTemplate.queryForObject(
                "SELECT id::text FROM connector_versions WHERE connector_id = ?::uuid ORDER BY version_number DESC LIMIT 1",
                String.class,
                connectorId);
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

    private String startPipeline(String jwt, String connectorId) {
        ResponseEntity<JsonNode> started = postAuth(jwt, "/api/connectors/" + connectorId + "/pipeline/start", Map.of());
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(started.getBody()).isNotNull();
        return started.getBody().get("executionId").asText();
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
