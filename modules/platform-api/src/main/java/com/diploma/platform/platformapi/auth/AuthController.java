package com.diploma.platform.platformapi.auth;

import java.util.Objects;

import com.diploma.platform.platformapi.security.JwtService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    private final JwtService jwtService;
    private final String adminUsername;
    private final String adminPassword;

    AuthController(
            JwtService jwtService,
            @Value("${app.auth.admin.username}") String adminUsername,
            @Value("${app.auth.admin.password}") String adminPassword) {
        this.jwtService = jwtService;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
    }

    @PostMapping("/login")
    LoginResponse login(@RequestBody LoginRequest request) {
        if (!Objects.equals(adminUsername, request.username()) || !Objects.equals(adminPassword, request.password())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        return new LoginResponse(jwtService.issueToken(request.username()));
    }

    record LoginRequest(String username, String password) {
    }

    record LoginResponse(String accessToken) {
    }
}
