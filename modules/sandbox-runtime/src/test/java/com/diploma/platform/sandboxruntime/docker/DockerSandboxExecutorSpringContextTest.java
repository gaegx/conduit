package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;

import com.diploma.platform.sandboxruntime.secret.CommandSecretDecryptor;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class DockerSandboxExecutorSpringContextTest {

    @Test
    void springCanCreateDockerSandboxExecutorBean() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of(
                    "sandbox-runtime.docker.image=busybox:1.36",
                    "sandbox-runtime.docker.memory-bytes=536870912",
                    "sandbox-runtime.docker.cpu-quota=50000",
                    "sandbox-runtime.docker.sandbox-duration-sec=5")
                    .applyTo(context);

            context.register(TestConfig.class, CommandSecretDecryptor.class, DockerSandboxExecutor.class);
            context.refresh();

            assertThat(context.getBean(DockerSandboxExecutor.class)).isNotNull();
        }
    }

    @Configuration
    static class TestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }
}
