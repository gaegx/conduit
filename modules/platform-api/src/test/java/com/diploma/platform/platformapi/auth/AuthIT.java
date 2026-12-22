package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "platform-api.redis.fact-consumer.enabled=false",
                "app.mail.enabled=false"
        })
@Testcontainers
class AuthIT {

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

    @Test
    void loginReturnsJwtForConfiguredAdmin() {
        ResponseEntity<LoginResponse> response = rest.postForEntity(
                "http://localhost:" + port + "/api/auth/login",
                Map.of("username", "admin", "password", "admin"),
                LoginResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().accessToken()).isNotBlank();
    }

    @Test
    void registerDoesNotReturnToken() {
        ResponseEntity<Map> response = rest.postForEntity(
                "http://localhost:" + port + "/api/auth/register",
                Map.of("username", "ivy", "email", "ivy@example.com", "password", "correct-horse", "locale", "en"),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).doesNotContainKey("accessToken");
    }

    @Test
    void loginBeforeVerificationReturnsEmailUnverified() {
        rest.postForEntity(
                "http://localhost:" + port + "/api/auth/register",
                Map.of("username", "ivy2", "email", "ivy2@example.com", "password", "correct-horse", "locale", "en"),
                Map.class);

        ResponseEntity<Map> response = rest.postForEntity(
                "http://localhost:" + port + "/api/auth/login",
                Map.of("username", "ivy2", "password", "correct-horse"),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).containsEntry("code", "EMAIL_UNVERIFIED");
        assertThat(response.getBody()).doesNotContainKey("accessToken");
    }

    @Test
    void preflightAllowsViteOriginWithAuthorizationHeader() {
        assertPreflightAllows("http://localhost:5173");
        assertPreflightAllows("http://127.0.0.1:5173");
    }

    private void assertPreflightAllows(String origin) {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin(origin);
        headers.setAccessControlRequestMethod(HttpMethod.GET);
        headers.setAccessControlRequestHeaders(java.util.List.of("authorization"));

        ResponseEntity<Void> response = rest.exchange(
                "http://localhost:" + port + "/api/connectors",
                HttpMethod.OPTIONS,
                new HttpEntity<>(headers),
                Void.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo(origin);
        assertThat(response.getHeaders().getAccessControlAllowHeaders())
                .anySatisfy(header -> assertThat(header).containsIgnoringCase("authorization"));
        assertThat(response.getHeaders().getAccessControlAllowMethods()).contains(HttpMethod.GET);
    }

    record LoginResponse(String accessToken) {
    }
}
