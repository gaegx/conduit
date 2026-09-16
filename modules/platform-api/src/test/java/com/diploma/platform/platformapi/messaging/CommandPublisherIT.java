package com.diploma.platform.platformapi.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.diploma.platform.events.EventEnvelopeJson;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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
class CommandPublisherIT {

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

    @Autowired
    StringRedisTemplate redisTemplate;

    @Test
    void startPipelinePublishesSandboxStartCommand() throws Exception {
        String jwt = login();
        JsonNode manifest = sampleManifest();
        String connectorId = createConnector(jwt, manifest);

        ResponseEntity<JsonNode> started = postAuth(jwt, "/api/connectors/" + connectorId + "/pipeline/start", Map.of());

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(started.getBody()).isNotNull();
        String executionId = started.getBody().get("executionId").asText();

        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream()
                .range(StreamNames.PLATFORM_COMMANDS, Range.unbounded());

        assertThat(records).hasSizeGreaterThanOrEqualTo(1);
        Map<Object, Object> body = records.getLast().getValue();
        assertThat(body).containsEntry("type", "sandbox.start");

        String payload = (String) body.get("payload");
        assertThat(payload).isNotBlank();
        var envelope = EventEnvelopeJson.fromJson(payload);
        assertThat(envelope.type().wireValue()).isEqualTo("sandbox.start");
        assertThat(envelope.connectorId()).isEqualTo(connectorId);
        assertThat(envelope.executionId()).isEqualTo(executionId);
        assertThat(envelope.versionId()).isNotBlank();
        assertThat(envelope.payload().get("mode").asText()).isEqualTo("SANDBOX");
        assertThat(envelope.payload().get("connectorId").asText()).isEqualTo(connectorId);
        assertThat(envelope.payload().get("executionId").asText()).isEqualTo(executionId);
        assertThat(envelope.payload().get("versionId").asText()).isEqualTo(envelope.versionId());
        assertThat(envelope.payload().get("manifest")).isEqualTo(manifest);
    }

    private String createConnector(String jwt, JsonNode manifest) {
        ResponseEntity<JsonNode> created = postAuth(jwt, "/api/connectors", Map.of(
                "name", "echo",
                "manifest", manifest));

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

    private HttpHeaders authHeaders(String jwt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        return headers;
    }

    record LoginResponse(String accessToken) {
    }
}
