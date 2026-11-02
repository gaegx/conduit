package com.diploma.platform.runner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class ConnectorMainTest {

    @Test
    void resolvesPrefixedAndExactSecrets() {
        Map<String, String> env = Map.of(
                "SECRET_OPENWEATHER_API_KEY", "from-prefix",
                "OTHER", "x");

        assertThat(ConnectorMain.resolveSecret(env, "OPENWEATHER_API_KEY"))
                .isEqualTo(Optional.of("from-prefix"));
        assertThat(ConnectorMain.resolveSecret(Map.of("OPENWEATHER_API_KEY", "exact"), "OPENWEATHER_API_KEY"))
                .isEqualTo(Optional.of("exact"));
        assertThat(ConnectorMain.resolveSecret(env, "MISSING")).isEmpty();
    }
}
