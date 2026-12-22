package com.diploma.platform.platformapi.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(100)
class ConnectorOwnerBackfill implements ApplicationRunner {

    private final UserRepository userRepository;
    private final JdbcTemplate jdbcTemplate;
    private final String adminUsername;

    ConnectorOwnerBackfill(
            UserRepository userRepository,
            JdbcTemplate jdbcTemplate,
            @Value("${app.auth.admin.username}") String adminUsername) {
        this.userRepository = userRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.adminUsername = adminUsername;
    }

    @Override
    public void run(ApplicationArguments args) {
        userRepository.findByUsername(adminUsername).ifPresent(admin -> jdbcTemplate.update(
                "UPDATE connectors SET created_by = ? WHERE created_by IS NULL",
                admin.id()));
    }
}
