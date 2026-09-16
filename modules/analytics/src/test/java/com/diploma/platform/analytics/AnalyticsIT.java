package com.diploma.platform.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AnalyticsIT {

    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Container
    static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(
            DockerImageName.parse("clickhouse/clickhouse-server:24.8-alpine"));

    @DynamicPropertySource
    static void configureContainers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", CLICKHOUSE::getJdbcUrl);
        registry.add("spring.datasource.username", CLICKHOUSE::getUsername);
        registry.add("spring.datasource.password", CLICKHOUSE::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("analytics.redis.poll-delay-ms", () -> "100");
        registry.add("app.jwt.secret", () -> JWT_SECRET);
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
    void ingestsTelemetryEnvelopeAndReturnsMetricsForExecutionAndStage() throws Exception {
        String connectorId = UUID.randomUUID().toString();
        String executionId = UUID.randomUUID().toString();
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.TELEMETRY_METRIC,
                connectorId,
                executionId,
                UUID.randomUUID().toString(),
                PipelineStageName.SANDBOX,
                Instant.parse("2026-09-16T12:00:00Z"),
                objectMapper.createObjectNode().put("durationMs", 42));

        redisTemplate.opsForStream().add("platform.telemetry", Map.of(
                "type", envelope.type().wireValue(),
                "payload", EventEnvelopeJson.toJson(envelope)));

        JsonNode metrics = waitForMetric(executionId, "SANDBOX");

        assertThat(metrics).hasSize(1);
        assertThat(metrics.get(0).get("eventId").asText()).isEqualTo(envelope.eventId());
        assertThat(metrics.get(0).get("type").asText()).isEqualTo("telemetry.metric");
        assertThat(metrics.get(0).get("connectorId").asText()).isEqualTo(connectorId);
        assertThat(metrics.get(0).get("executionId").asText()).isEqualTo(executionId);
        assertThat(metrics.get(0).get("stage").asText()).isEqualTo("SANDBOX");
        assertThat(metrics.get(0).get("payload").get("durationMs").asInt()).isEqualTo(42);
    }

    @Test
    void preflightAllowsViteOriginWithAuthorizationHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin("http://localhost:5173");
        headers.setAccessControlRequestMethod(HttpMethod.GET);
        headers.setAccessControlRequestHeaders(java.util.List.of("authorization"));

        ResponseEntity<Void> response = rest.exchange(
                "http://localhost:" + port + "/api/metrics?executionId=execution-1",
                HttpMethod.OPTIONS,
                new HttpEntity<>(headers),
                Void.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo("http://localhost:5173");
        assertThat(response.getHeaders().getAccessControlAllowHeaders())
                .anySatisfy(header -> assertThat(header).isEqualToIgnoringCase("authorization"));
        assertThat(response.getHeaders().getAccessControlAllowMethods()).contains(HttpMethod.GET);
    }

    private JsonNode waitForMetric(String executionId, String stage) throws InterruptedException {
        AssertionError last = null;
        for (int i = 0; i < 60; i++) {
            ResponseEntity<JsonNode> response = rest.exchange(
                    "http://localhost:" + port + "/api/metrics?executionId=" + executionId + "&stage=" + stage,
                    HttpMethod.GET,
                    new HttpEntity<>(authHeaders()),
                    JsonNode.class);
            try {
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody()).isNotNull();
                assertThat(response.getBody()).hasSize(1);
                return response.getBody();
            } catch (AssertionError e) {
                last = e;
                Thread.sleep(100);
            }
        }
        throw last == null ? new AssertionError("Metric was not ingested") : last;
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(issueToken());
        return headers;
    }

    private String issueToken() {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secretKey()));
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("analytics-it")
                .subject("admin")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plus(1, ChronoUnit.HOURS))
                .build();
        return encoder.encode(JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader.with(MacAlgorithm.HS256).build(),
                claims)).getTokenValue();
    }

    private SecretKey secretKey() {
        return new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
