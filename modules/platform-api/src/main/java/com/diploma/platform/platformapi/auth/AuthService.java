package com.diploma.platform.platformapi.auth;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.diploma.platform.platformapi.mail.MailMessages;
import com.diploma.platform.platformapi.mail.MailTransport;

@Service
class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._-]{3,64}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailVerificationService emailVerificationService;
    private final PasswordResetService passwordResetService;
    private final MailTransport mailTransport;
    private final String adminUsername;
    private final String publicUrl;
    private final String dummyHash;

    AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            EmailVerificationService emailVerificationService,
            PasswordResetService passwordResetService,
            MailTransport mailTransport,
            @Value("${app.auth.admin.username}") String adminUsername,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailVerificationService = emailVerificationService;
        this.passwordResetService = passwordResetService;
        this.mailTransport = mailTransport;
        this.adminUsername = adminUsername;
        this.publicUrl = publicUrl;
        this.dummyHash = passwordEncoder.encode("unused-dummy-password");
    }

    RegisterResult register(String username, String email, String password, String locale) {
        validateUsernameAndPassword(username, password);
        String normalizedEmail = requireValidEmail(email);
        String mailLocale = normalizeLocale(locale);
        if (userRepository.findByUsername(username).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username is already taken");
        }
        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        UUID userId = UUID.randomUUID();
        try {
            userRepository.insert(userId, username, passwordEncoder.encode(password), normalizedEmail, mailLocale);
        } catch (DataIntegrityViolationException ex) {
            throw conflictFromIntegrityViolation(ex);
        }
        return sendVerification(userId, normalizedEmail, mailLocale, true);
    }

    LoginDecision login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return LoginDecision.INVALID;
        }

        Optional<UserAccount> user = userRepository.findByUsername(username);
        String hash = user.map(UserAccount::passwordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(password, hash);
        if (user.isEmpty() || !matches) {
            return LoginDecision.INVALID;
        }

        UserAccount account = user.get();
        if (adminUsername.equals(account.username())) {
            return LoginDecision.OK;
        }
        if (account.email() == null || account.email().isBlank()) {
            return LoginDecision.EMAIL_REQUIRED;
        }
        if (account.emailVerifiedAt() == null) {
            return LoginDecision.EMAIL_UNVERIFIED;
        }
        return LoginDecision.OK;
    }

    boolean authenticate(String username, String password) {
        return login(username, password) == LoginDecision.OK;
    }

    @Transactional
    void verify(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Verification link is invalid or expired");
        }
        UUID userId = emailVerificationService.consume(rawToken);
        userRepository.markEmailVerified(userId, OffsetDateTime.now());
    }

    RegisterResult bindEmail(String username, String password, String email, String locale) {
        Optional<UserAccount> found = userRepository.findByUsername(username);
        String hash = found.map(UserAccount::passwordHash).orElse(dummyHash);
        boolean matches = password != null && passwordEncoder.matches(password, hash);
        if (found.isEmpty() || !matches) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        UserAccount account = found.get();
        if (account.email() != null && !account.email().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        String normalizedEmail = requireValidEmail(email);
        String mailLocale = normalizeLocale(locale);
        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        try {
            userRepository.bindEmail(account.id(), normalizedEmail, mailLocale);
        } catch (DataIntegrityViolationException ex) {
            throw conflictFromIntegrityViolation(ex);
        }
        return sendVerification(account.id(), normalizedEmail, mailLocale, true);
    }

    void resendVerification(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        Optional<UserAccount> found = userRepository.findByEmail(normalizedEmail);
        if (found.isEmpty() || found.get().emailVerifiedAt() != null) {
            return;
        }
        emailVerificationService.reserveResend(normalizedEmail);
        UserAccount account = found.get();
        sendVerification(account.id(), normalizedEmail, account.mailLocale(), false);
    }

    void forgotPassword(String email, String locale) {
        if (email == null || email.isBlank()) {
            return;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(normalizedEmail).matches()) {
            return;
        }
        if (!passwordResetService.tryCount(normalizedEmail)) {
            return;
        }
        Optional<UserAccount> found = userRepository.findByEmail(normalizedEmail);
        if (found.isEmpty() || found.get().emailVerifiedAt() == null) {
            return;
        }
        String mailLocale = normalizeLocale(locale);
        String raw = passwordResetService.issue(found.get().id());
        String body = MailMessages.reset(mailLocale, publicUrl + "/reset?token=" + raw);
        try {
            mailTransport.send(normalizedEmail, MailMessages.resetSubject(mailLocale), body);
        } catch (RuntimeException ex) {
            log.warn("Password reset mail was not sent to {}", normalizedEmail, ex);
        }
    }

    @Transactional
    void resetPassword(String rawToken, String password) {
        if (password == null || password.length() < 10 || password.length() > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be 10-72 characters");
        }
        UUID userId = passwordResetService.consume(rawToken);
        userRepository.updatePasswordHashById(userId, passwordEncoder.encode(password));
    }

    private RegisterResult sendVerification(UUID userId, String email, String locale, boolean recordAfterSuccess) {
        String raw = emailVerificationService.issue(userId);
        String body = MailMessages.verification(locale, publicUrl + "/verify?token=" + raw);
        try {
            mailTransport.send(email, MailMessages.verificationSubject(locale), body);
            if (recordAfterSuccess) {
                emailVerificationService.recordSend(email);
            }
            return new RegisterResult(true);
        } catch (RuntimeException ex) {
            log.warn("Verification mail was not sent to {}", email, ex);
            return new RegisterResult(false);
        }
    }

    private static ResponseStatusException conflictFromIntegrityViolation(DataIntegrityViolationException ex) {
        if (isEmailUniqueViolation(ex)) {
            return new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        throw ex;
    }

    private static boolean isEmailUniqueViolation(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains("users_email_unique")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static void validateUsernameAndPassword(String username, String password) {
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username must be 3-64 characters: letters, digits, dot, underscore, hyphen");
        }
        if (password == null || password.length() < 10 || password.length() > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be 10-72 characters");
        }
    }

    private static String requireValidEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email is required");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(normalized).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email is invalid");
        }
        return normalized;
    }

    private static String normalizeLocale(String locale) {
        if ("ru".equals(locale) || "en".equals(locale)) {
            return locale;
        }
        return null;
    }
}
