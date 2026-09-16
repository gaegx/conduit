package com.diploma.platform.platformapi.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "platform-api.redis.fact-consumer.enabled=false")
@AutoConfigureMockMvc
@Testcontainers
class SseTokenAuthIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PG::getJdbcUrl);
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
    }

    @Autowired
    MockMvc mockMvc;

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Test
    void streamAcceptsJwtFromTokenQueryParam() throws Exception {
        String jwt = login();

        mockMvc.perform(get("/api/executions/{id}/stream", UUID.randomUUID())
                        .param("token", jwt)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk());
    }

    @Test
    void streamWithoutAuthReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/executions/{id}/stream", UUID.randomUUID())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());
    }

    private String login() {
        ResponseEntity<LoginResponse> response = rest.postForEntity(
                "http://localhost:" + port + "/api/auth/login",
                Map.of("username", "admin", "password", "admin"),
                LoginResponse.class);
        return response.getBody().accessToken();
    }

    record LoginResponse(String accessToken) {
    }
}
