package com.diploma.platform.research.fetch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SsrfGuardTest {

    private final SsrfGuard guard = new SsrfGuard();

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost/openapi.yaml",
            "http://127.0.0.1/openapi.yaml",
            "https://127.0.0.1:8443/spec",
            "http://10.0.0.1/openapi.yaml",
            "http://192.168.1.1/docs",
            "http://169.254.169.254/latest/meta-data/",
            "file:///etc/passwd",
            "ftp://example.com/openapi.yaml",
            "http://user:secret@example.com/openapi.yaml"
    })
    void rejectsBlockedUrls(String url) {
        assertThatThrownBy(() -> guard.validate(url))
                .isInstanceOf(SsrfBlockedException.class);
    }
}
