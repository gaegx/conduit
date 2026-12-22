package com.diploma.platform.platformapi.auth;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
class AdminUserSeeder implements ApplicationRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String adminUsername;
    private final String adminPassword;

    AdminUserSeeder(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.auth.admin.username}") String adminUsername,
            @Value("${app.auth.admin.password}") String adminPassword) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (adminUsername == null || adminUsername.isBlank() || adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalStateException("app.auth.admin.username and app.auth.admin.password must be set");
        }
        userRepository.findByUsername(adminUsername).ifPresentOrElse(
                existing -> {
                    if (!passwordEncoder.matches(adminPassword, existing.passwordHash())) {
                        userRepository.updatePasswordHash(adminUsername, passwordEncoder.encode(adminPassword));
                    }
                },
                () -> userRepository.insert(UUID.randomUUID(), adminUsername, passwordEncoder.encode(adminPassword)));
    }
}
