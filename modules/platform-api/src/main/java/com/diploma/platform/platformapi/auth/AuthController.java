package com.diploma.platform.platformapi.auth;

import com.diploma.platform.platformapi.security.JwtService;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    private final JwtService jwtService;
    private final AuthService authService;

    AuthController(JwtService jwtService, AuthService authService) {
        this.jwtService = jwtService;
        this.authService = authService;
    }

    @PostMapping("/register")
    ResponseEntity<RegisterResponse> register(@RequestBody RegisterRequest request) {
        RegisterResult result = authService.register(request.username(), request.email(), request.password(), request.locale());
        return ResponseEntity.status(HttpStatus.CREATED).body(new RegisterResponse(result.mailSent()));
    }

    @PostMapping("/login")
    LoginResponse login(@RequestBody LoginRequest request) {
        LoginDecision decision = authService.login(request.username(), request.password());
        return switch (decision) {
            case OK -> new LoginResponse(jwtService.issueToken(request.username()));
            case INVALID -> throw new AuthRejectedException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials");
            case EMAIL_UNVERIFIED -> throw new AuthRejectedException(HttpStatus.FORBIDDEN, "EMAIL_UNVERIFIED", "Confirm the email before signing in");
            case EMAIL_REQUIRED -> throw new AuthRejectedException(HttpStatus.FORBIDDEN, "EMAIL_REQUIRED", "Add an email before signing in");
        };
    }

    @PostMapping("/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(@RequestBody VerifyRequest request) {
        authService.verify(request.token());
    }

    @PostMapping("/bind-email")
    ResponseEntity<RegisterResponse> bindEmail(@RequestBody BindEmailRequest request) {
        RegisterResult result = authService.bindEmail(request.username(), request.password(), request.email(), request.locale());
        return ResponseEntity.status(HttpStatus.CREATED).body(new RegisterResponse(result.mailSent()));
    }

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resendVerification(@RequestBody ResendVerificationRequest request) {
        authService.resendVerification(request.email());
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgotPassword(@RequestBody ForgotPasswordRequest request) {
        authService.forgotPassword(request.email(), request.locale());
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.password());
    }

    record LoginRequest(String username, String password) {
    }

    record LoginResponse(String accessToken) {
    }

    record RegisterRequest(String username, String email, String password, String locale) {
    }

    record RegisterResponse(boolean mailSent) {
    }

    record VerifyRequest(String token) {
    }

    record BindEmailRequest(String username, String password, String email, String locale) {
    }

    record ResendVerificationRequest(String email) {
    }

    record ForgotPasswordRequest(String email, String locale) {
    }

    record ResetPasswordRequest(String token, String password) {
    }
}
