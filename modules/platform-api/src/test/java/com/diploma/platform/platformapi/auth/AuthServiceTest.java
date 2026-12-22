package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import com.diploma.platform.platformapi.mail.MailTransport;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private EmailVerificationService emailVerificationService;

    @Mock
    private PasswordResetService passwordResetService;

    @Mock
    private MailTransport mailTransport;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository,
                passwordEncoder,
                emailVerificationService,
                passwordResetService,
                mailTransport,
                "admin",
                "http://localhost:5173");
    }

    @Test
    void hashesPasswordAndAcceptsMatchingCredentials() {
        String hash = passwordEncoder.encode("admin");

        assertThat(hash).isNotEqualTo("admin");
        assertThat(hash).startsWith("$2");
        assertThat(passwordEncoder.matches("admin", hash)).isTrue();

        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new UserAccount(UUID.randomUUID(), "admin", hash, null, null, null)));

        assertThat(authService.authenticate("admin", "admin")).isTrue();
    }

    @Test
    void rejectsWrongPassword() {
        String hash = passwordEncoder.encode("admin");
        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new UserAccount(UUID.randomUUID(), "admin", hash, null, null, null)));

        assertThat(authService.authenticate("admin", "wrong")).isFalse();
    }

    @Test
    void rejectsUnknownUser() {
        when(userRepository.findByUsername("nobody")).thenReturn(Optional.empty());

        assertThat(authService.authenticate("nobody", "admin")).isFalse();
    }

    @Test
    void rejectsBlankCredentials() {
        assertThat(authService.authenticate(null, "admin")).isFalse();
        assertThat(authService.authenticate("admin", null)).isFalse();
        assertThat(authService.authenticate(" ", "admin")).isFalse();
        assertThat(authService.authenticate("admin", " ")).isFalse();
    }

    @Test
    void registerStoresUnverifiedEmailAndDoesNotTreatTheUserAsSignedIn() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(any())).thenReturn("raw-token");

        RegisterResult result = authService.register("alice", "Alice@Example.com", "correct-horse", "ru");

        assertThat(result.mailSent()).isTrue();
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(userRepository).insert(any(), eq("alice"), hash.capture(), eq("alice@example.com"), eq("ru"));
        assertThat(hash.getValue()).isNotEqualTo("correct-horse");
        assertThat(passwordEncoder.matches("correct-horse", hash.getValue())).isTrue();
        verify(mailTransport).send(eq("alice@example.com"), eq("Подтвердите почту Conduit"), contains("/verify?token="));
    }

    @Test
    void loginBeforeVerificationIsRejected() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "alice", hash, "alice@example.com", null, "en")));

        assertThat(authService.login("alice", "correct-horse")).isEqualTo(LoginDecision.EMAIL_UNVERIFIED);
    }

    @Test
    void adminLoginDoesNotRequireEmail() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "admin", hash, null, null, null)));

        assertThat(authService.login("admin", "correct-horse")).isEqualTo(LoginDecision.OK);
    }

    @Test
    void existingUserWithoutEmailMustBindOne() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "bob", hash, null, null, null)));

        assertThat(authService.login("bob", "correct-horse")).isEqualTo(LoginDecision.EMAIL_REQUIRED);
    }

    @Test
    void wrongPasswordStaysInvalidEvenWhenEmailIsUnverified() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "alice", hash, "alice@example.com", null, "en")));

        assertThat(authService.login("alice", "nope-nope-nope")).isEqualTo(LoginDecision.INVALID);
    }

    @Test
    void verifiedUserCanLogin() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(
                new UserAccount(
                        UUID.randomUUID(),
                        "alice",
                        hash,
                        "alice@example.com",
                        OffsetDateTime.parse("2026-12-21T00:00:00Z"),
                        "en")));

        assertThat(authService.login("alice", "correct-horse")).isEqualTo(LoginDecision.OK);
    }

    @Test
    void adminWithUnverifiedEmailStillLogsIn() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "admin", hash, "admin@example.com", null, "en")));

        assertThat(authService.login("admin", "correct-horse")).isEqualTo(LoginDecision.OK);
    }

    @Test
    void rejectsDuplicateUsername() {
        when(userRepository.findByUsername("alice"))
                .thenReturn(Optional.of(new UserAccount(UUID.randomUUID(), "alice", "hash", null, null, null)));

        assertThatThrownBy(() -> authService.register("alice", "alice@example.com", "correct-horse", "en"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsShortPassword() {
        assertThatThrownBy(() -> authService.register("alice", "alice@example.com", "short", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsInvalidEmail() {
        assertThatThrownBy(() -> authService.register("alice", "not-an-email", "correct-horse", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsBlankEmail() {
        assertThatThrownBy(() -> authService.register("alice", "  ", "correct-horse", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsDuplicateEmail() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "other", "hash", "alice@example.com", null, "en")));

        assertThatThrownBy(() -> authService.register("alice", "Alice@Example.com", "correct-horse", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException status = (ResponseStatusException) ex;
                    assertThat(status.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(status.getReason()).isEqualTo("Email is already registered");
                });
    }

    @Test
    void storesUnknownLocaleAsNull() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(any())).thenReturn("raw-token");

        authService.register("alice", "alice@example.com", "correct-horse", "de");

        verify(userRepository).insert(any(), eq("alice"), any(), eq("alice@example.com"), eq(null));
    }

    @Test
    void registerKeepsUserWhenMailSendFails() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(any())).thenReturn("raw-token");
        org.mockito.Mockito.doThrow(new RuntimeException("smtp down"))
                .when(mailTransport).send(any(), any(), any());

        RegisterResult result = authService.register("alice", "alice@example.com", "correct-horse", "en");

        assertThat(result.mailSent()).isFalse();
        verify(userRepository).insert(any(), eq("alice"), any(), eq("alice@example.com"), eq("en"));
    }

    @Test
    void verifyMarksEmailVerified() {
        UUID userId = UUID.randomUUID();
        when(emailVerificationService.consume("raw-token")).thenReturn(userId);

        authService.verify("raw-token");

        verify(userRepository).markEmailVerified(eq(userId), any());
    }

    @Test
    void blankVerifyTokenIsRejected() {
        assertThatThrownBy(() -> authService.verify(" "))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(userRepository, never()).markEmailVerified(any(), any());
    }

    @Test
    void registerMapsUniqueEmailViolationToConflict() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new org.springframework.dao.DuplicateKeyException("users_email_unique"))
                .when(userRepository).insert(any(), eq("alice"), any(), eq("alice@example.com"), eq("en"));

        assertThatThrownBy(() -> authService.register("alice", "alice@example.com", "correct-horse", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException status = (ResponseStatusException) ex;
                    assertThat(status.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(status.getReason()).isEqualTo("Email is already registered");
                });
    }

    @Test
    void bindEmailMapsUniqueEmailViolationToConflict() {
        UUID userId = UUID.randomUUID();
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
                new UserAccount(userId, "bob", hash, null, null, null)));
        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new org.springframework.dao.DuplicateKeyException("users_email_unique"))
                .when(userRepository).bindEmail(userId, "bob@example.com", "en");

        assertThatThrownBy(() -> authService.bindEmail("bob", "correct-horse", "bob@example.com", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException status = (ResponseStatusException) ex;
                    assertThat(status.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(status.getReason()).isEqualTo("Email is already registered");
                });
    }

    @Test
    void bindEmailRequiresMatchingPassword() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "bob", hash, null, null, null)));

        assertThatThrownBy(() -> authService.bindEmail("bob", "wrong-password", "bob@example.com", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void bindEmailRejectsUserWhoAlreadyHasEmail() {
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "bob", hash, "bob@example.com", null, "en")));

        assertThatThrownBy(() -> authService.bindEmail("bob", "correct-horse", "other@example.com", "en"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void bindEmailStoresUnverifiedEmailAndSendsMail() {
        UUID userId = UUID.randomUUID();
        String hash = passwordEncoder.encode("correct-horse");
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
                new UserAccount(userId, "bob", hash, null, null, null)));
        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(userId)).thenReturn("raw-token");

        RegisterResult result = authService.bindEmail("bob", "correct-horse", "Bob@Example.com", "ru");

        assertThat(result.mailSent()).isTrue();
        verify(userRepository).bindEmail(userId, "bob@example.com", "ru");
        verify(mailTransport).send(eq("bob@example.com"), eq("Подтвердите почту Conduit"), contains("/verify?token="));
    }

    @Test
    void resendDoesNothingWhenNoUnverifiedUserOwnsTheEmail() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        authService.resendVerification("Nobody@Example.com");

        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void resendDoesNothingWhenEmailIsAlreadyVerified() {
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(
                        UUID.randomUUID(),
                        "alice",
                        "hash",
                        "alice@example.com",
                        OffsetDateTime.parse("2026-12-21T00:00:00Z"),
                        "en")));

        authService.resendVerification("alice@example.com");

        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void resendThrowsWhenLimitReached() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(userId, "alice", "hash", "alice@example.com", null, "en")));
        org.mockito.Mockito.doThrow(new AuthRejectedException(429, "RESEND_LIMIT", "Wait before requesting another message"))
                .when(emailVerificationService).reserveResend("alice@example.com");

        assertThatThrownBy(() -> authService.resendVerification("alice@example.com"))
                .isInstanceOf(AuthRejectedException.class)
                .satisfies(ex -> {
                    AuthRejectedException rejected = (AuthRejectedException) ex;
                    assertThat(rejected.status()).isEqualTo(429);
                    assertThat(rejected.code()).isEqualTo("RESEND_LIMIT");
                    assertThat(rejected.getMessage()).isEqualTo("Wait before requesting another message");
                });
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void resendThrowsWhenHourlyLimitReached() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(userId, "alice", "hash", "alice@example.com", null, "en")));
        org.mockito.Mockito.doThrow(new AuthRejectedException(429, "RESEND_LIMIT", "Wait before requesting another message"))
                .when(emailVerificationService).reserveResend("alice@example.com");

        assertThatThrownBy(() -> authService.resendVerification("alice@example.com"))
                .isInstanceOf(AuthRejectedException.class)
                .satisfies(ex -> {
                    AuthRejectedException rejected = (AuthRejectedException) ex;
                    assertThat(rejected.status()).isEqualTo(429);
                    assertThat(rejected.code()).isEqualTo("RESEND_LIMIT");
                });
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void resendIssuesTokenAndSendsWhenUnderLimit() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(userId, "alice", "hash", "alice@example.com", null, "ru")));
        when(emailVerificationService.issue(userId)).thenReturn("raw-token");

        authService.resendVerification("Alice@Example.com");

        verify(emailVerificationService).reserveResend("alice@example.com");
        verify(mailTransport).send(eq("alice@example.com"), eq("Подтвердите почту Conduit"), contains("/verify?token="));
    }

    @Test
    void registerWithEnglishLocaleSendsEnglishVerificationSubject() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(any())).thenReturn("raw-token");

        authService.register("alice", "alice@example.com", "correct-horse", "en");

        verify(mailTransport).send(eq("alice@example.com"), eq("Confirm your Conduit email"), contains("/verify?token="));
    }

    @Test
    void registerWithUnknownLocaleSendsBilingualVerificationSubject() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(emailVerificationService.issue(any())).thenReturn("raw-token");

        authService.register("alice", "alice@example.com", "correct-horse", "de");

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        verify(mailTransport).send(eq("alice@example.com"), subject.capture(), contains("/verify?token="));
        assertThat(subject.getValue()).contains("Подтвердите почту Conduit");
        assertThat(subject.getValue()).contains("Confirm your Conduit email");
    }

    @Test
    void forgotPasswordSendsNothingForAnUnknownEmail() {
        when(passwordResetService.tryCount("nobody@example.com")).thenReturn(true);
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        authService.forgotPassword("Nobody@Example.com", "en");

        verify(passwordResetService, never()).issue(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void forgotPasswordSendsNothingWhenEmailIsUnverified() {
        when(passwordResetService.tryCount("alice@example.com")).thenReturn(true);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(UUID.randomUUID(), "alice", "hash", "alice@example.com", null, "en")));

        authService.forgotPassword("alice@example.com", "ru");

        verify(passwordResetService, never()).issue(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void forgotPasswordSendsNothingForAMalformedEmail() {
        authService.forgotPassword("not-an-email", "en");

        verify(passwordResetService, never()).tryCount(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void forgotPasswordSendsResetMailForAVerifiedEmail() {
        UUID userId = UUID.randomUUID();
        when(passwordResetService.tryCount("alice@example.com")).thenReturn(true);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(
                        userId,
                        "alice",
                        "hash",
                        "alice@example.com",
                        OffsetDateTime.parse("2026-12-21T00:00:00Z"),
                        "ru")));
        when(passwordResetService.issue(userId)).thenReturn("raw-reset");

        authService.forgotPassword("Alice@Example.com", "en");

        verify(mailTransport).send(
                eq("alice@example.com"),
                eq("Reset your Conduit password"),
                contains("/reset?token=raw-reset"));
    }

    @Test
    void forgotPasswordInsideTheLimitSendsNothingAndKeepsTheExistingToken() {
        when(passwordResetService.tryCount("alice@example.com")).thenReturn(false);

        authService.forgotPassword("alice@example.com", "en");

        verify(userRepository, never()).findByEmail(any());
        verify(passwordResetService, never()).issue(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void forgotPasswordMailFailureDoesNotThrow() {
        UUID userId = UUID.randomUUID();
        when(passwordResetService.tryCount("alice@example.com")).thenReturn(true);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(
                new UserAccount(
                        userId,
                        "alice",
                        "hash",
                        "alice@example.com",
                        OffsetDateTime.parse("2026-12-21T00:00:00Z"),
                        "en")));
        when(passwordResetService.issue(userId)).thenReturn("raw-reset");
        org.mockito.Mockito.doThrow(new IllegalStateException("smtp down"))
                .when(mailTransport).send(any(), any(), any());

        authService.forgotPassword("alice@example.com", "en");

        verify(passwordResetService).issue(userId);
    }

    @Test
    void resetPasswordUpdatesTheHash() {
        UUID userId = UUID.randomUUID();
        when(passwordResetService.consume("raw-reset")).thenReturn(userId);

        authService.resetPassword("raw-reset", "new-correct-horse");

        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(userRepository).updatePasswordHashById(eq(userId), hash.capture());
        assertThat(passwordEncoder.matches("new-correct-horse", hash.getValue())).isTrue();
    }

    @Test
    void resetPasswordRejectsAShortPasswordWithoutConsumingTheToken() {
        assertThatThrownBy(() -> authService.resetPassword("raw-reset", "short"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(passwordResetService, never()).consume(any());
        verify(userRepository, never()).updatePasswordHashById(any(), any());
    }
}
