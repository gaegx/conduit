package com.diploma.platform.platformapi.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class PasswordResetService {

    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    PasswordResetService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    boolean tryCount(String email) {
        lockEmail(email);
        if (countSends(email, "1 minute") >= 1 || countSends(email, "1 hour") >= 5) {
            return false;
        }
        jdbc.update(
                "INSERT INTO password_reset_sends (id, email) VALUES (?, ?)",
                UUID.randomUUID(), email);
        return true;
    }

    @Transactional
    String issue(UUID userId) {
        lockUser(userId);
        jdbc.update("UPDATE password_reset_tokens SET consumed_at = now() WHERE user_id = ? AND consumed_at IS NULL", userId);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update(
                "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), userId, sha256(raw), OffsetDateTime.now().plusHours(1));
        return raw;
    }

    @Transactional
    UUID consume(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalidToken();
        }
        List<UUID> userIds = jdbc.query(
                """
                UPDATE password_reset_tokens
                SET consumed_at = now()
                WHERE token_hash = ? AND consumed_at IS NULL AND expires_at > now()
                RETURNING user_id
                """,
                (rs, rowNum) -> rs.getObject("user_id", UUID.class),
                sha256(raw));
        if (userIds.size() != 1) {
            throw invalidToken();
        }
        return userIds.getFirst();
    }

    private void lockUser(UUID userId) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", userId.toString());
    }

    private void lockEmail(String email) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", email);
    }

    private int countSends(String email, String interval) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM password_reset_sends WHERE email = ? AND sent_at >= now() - (?::interval)",
                Integer.class,
                email,
                interval);
        return count == null ? 0 : count;
    }

    private static ResponseStatusException invalidToken() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reset link is invalid or expired");
    }

    static String sha256(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required", ex);
        }
    }
}
