package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class DockerSandboxExecutorSpringContextTest {

    @Test
    void springCanCreateDockerSandboxExecutorBean() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of(
                    "sandbox-runtime.docker.image=busybox:1.36",
                    "sandbox-runtime.docker.memory-bytes=536870912",
                    "sandbox-runtime.docker.cpu-quota=50000")
                    .applyTo(context);

            context.register(DockerSandboxExecutor.class);
            context.refresh();

            assertThat(context.getBean(DockerSandboxExecutor.class)).isNotNull();
        }
    }
}
