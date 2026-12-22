package com.diploma.platform.platformapi.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

class SecurityConfigCorsTest {

    @Test
    void loginPreflightAllowsDeployedUiOrigin() {
        SecurityConfig config = new SecurityConfig("http://localhost:5173,http://185.209.222.190:5173");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");

        CorsConfiguration cors = config.corsConfigurationSource().getCorsConfiguration(request);

        assertThat(cors).isNotNull();
        assertThat(cors.checkOrigin("http://185.209.222.190:5173"))
                .isEqualTo("http://185.209.222.190:5173");
        assertThat(cors.checkOrigin("http://localhost:5173")).isEqualTo("http://localhost:5173");
    }
}
