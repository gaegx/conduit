package com.diploma.platform.platformapi.auth;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.diploma.platform.platformapi.security.JwtService;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private AuthService authService;

    @Mock
    private JwtService jwtService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(jwtService, authService))
                .setControllerAdvice(new AuthExceptionHandler())
                .build();
    }

    @Test
    void registerDoesNotReturnToken() throws Exception {
        when(authService.register("ivy", "ivy@example.com", "correct-horse", "en"))
                .thenReturn(new RegisterResult(false));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ivy\",\"email\":\"ivy@example.com\",\"password\":\"correct-horse\",\"locale\":\"en\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.mailSent").value(false));
    }

    @Test
    void loginBeforeVerificationReturnsEmailUnverified() throws Exception {
        when(authService.login("ivy2", "correct-horse")).thenReturn(LoginDecision.EMAIL_UNVERIFIED);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ivy2\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_UNVERIFIED"))
                .andExpect(jsonPath("$.message").value("Confirm the email before signing in"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void loginWithoutEmailReturnsEmailRequired() throws Exception {
        when(authService.login("bob", "correct-horse")).thenReturn(LoginDecision.EMAIL_REQUIRED);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Add an email before signing in"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void invalidLoginReturnsInvalidCredentials() throws Exception {
        when(authService.login("ivy", "wrong-password")).thenReturn(LoginDecision.INVALID);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ivy\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid credentials"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void verifiedLoginReturnsAccessToken() throws Exception {
        when(authService.login("admin", "admin")).thenReturn(LoginDecision.OK);
        when(jwtService.issueToken("admin")).thenReturn("jwt-token");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("jwt-token"));
    }

    @Test
    void verifyAcceptsTokenAndReturnsNoContent() throws Exception {
        mockMvc.perform(post("/api/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"raw-token\"}"))
                .andExpect(status().isNoContent());

        verify(authService).verify("raw-token");
    }

    @Test
    void bindEmailReturnsCreatedWithMailSent() throws Exception {
        when(authService.bindEmail("bob", "correct-horse", "bob@example.com", "ru"))
                .thenReturn(new RegisterResult(true));

        mockMvc.perform(post("/api/auth/bind-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob\",\"password\":\"correct-horse\",\"email\":\"bob@example.com\",\"locale\":\"ru\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mailSent").value(true))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void resendVerificationReturnsNoContent() throws Exception {
        mockMvc.perform(post("/api/auth/resend-verification")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ivy@example.com\"}"))
                .andExpect(status().isNoContent());

        verify(authService).resendVerification("ivy@example.com");
    }

    @Test
    void resendLimitReturnsTooManyRequests() throws Exception {
        doThrow(new AuthRejectedException(429, "RESEND_LIMIT", "Wait before requesting another message"))
                .when(authService).resendVerification("ivy@example.com");

        mockMvc.perform(post("/api/auth/resend-verification")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ivy@example.com\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RESEND_LIMIT"))
                .andExpect(jsonPath("$.message").value("Wait before requesting another message"));
    }

    @Test
    void registerConflictReturnsReadableMessage() throws Exception {
        when(authService.register("ivy", "ivy@example.com", "correct-horse", "en"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ivy\",\"email\":\"ivy@example.com\",\"password\":\"correct-horse\",\"locale\":\"en\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email is already registered"));
    }

    @Test
    void registerBadRequestReturnsReadableMessage() throws Exception {
        when(authService.register(eq("ivy"), isNull(), eq("correct-horse"), eq("en")))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email is required"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ivy\",\"password\":\"correct-horse\",\"locale\":\"en\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Email is required"));
    }

    @Test
    void bindEmailUnauthorizedReturnsReadableMessage() throws Exception {
        when(authService.bindEmail("bob", "wrong-password", "bob@example.com", "en"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        mockMvc.perform(post("/api/auth/bind-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob\",\"password\":\"wrong-password\",\"email\":\"bob@example.com\",\"locale\":\"en\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid credentials"));
    }

    @Test
    void forgotPasswordReturnsNoContent() throws Exception {
        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ivy@example.com\",\"locale\":\"en\"}"))
                .andExpect(status().isNoContent());

        verify(authService).forgotPassword("ivy@example.com", "en");
    }

    @Test
    void resetPasswordReturnsNoContent() throws Exception {
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"raw-reset\",\"password\":\"new-correct-horse\"}"))
                .andExpect(status().isNoContent());

        verify(authService).resetPassword("raw-reset", "new-correct-horse");
    }

    @Test
    void resetPasswordRejectsAnInvalidToken() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reset link is invalid or expired"))
                .when(authService).resetPassword("bad-token", "new-correct-horse");

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"bad-token\",\"password\":\"new-correct-horse\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Reset link is invalid or expired"));
    }

    @Test
    void verifyInvalidTokenReturnsReadableMessage() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Verification link is invalid or expired"))
                .when(authService).verify("bad-token");

        mockMvc.perform(post("/api/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"bad-token\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Verification link is invalid or expired"));
    }
}
