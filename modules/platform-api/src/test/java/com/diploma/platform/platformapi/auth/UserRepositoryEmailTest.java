package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "platform-api.redis.fact-consumer.enabled=false")
@Testcontainers
class UserRepositoryEmailTest {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PG::getJdbcUrl);
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
    }

    @Autowired
    private UserRepository userRepository;

    @Test
    void storesLowercaseEmailAndFindsIt() {
        UUID id = UUID.randomUUID();
        userRepository.insert(id, "alice", "hash", "Alice@Example.com", "ru");

        UserAccount stored = userRepository.findByEmail("alice@example.com").orElseThrow();
        assertThat(stored.email()).isEqualTo("alice@example.com");
        assertThat(stored.emailVerifiedAt()).isNull();
        assertThat(stored.mailLocale()).isEqualTo("ru");
    }
}
