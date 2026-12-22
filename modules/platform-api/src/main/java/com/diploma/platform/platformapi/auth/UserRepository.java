package com.diploma.platform.platformapi.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class UserRepository {

    private static final String USER_COLUMNS =
            "id, username, password_hash, email, email_verified_at, mail_locale";

    private final JdbcTemplate jdbcTemplate;

    UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    Optional<UserAccount> findByUsername(String username) {
        List<UserAccount> rows = jdbcTemplate.query(
                "SELECT " + USER_COLUMNS + " FROM users WHERE username = ?",
                (rs, rowNum) -> mapUser(rs),
                username);
        return rows.stream().findFirst();
    }

    Optional<UserAccount> findByEmail(String email) {
        List<UserAccount> rows = jdbcTemplate.query(
                "SELECT " + USER_COLUMNS + " FROM users WHERE email = ?",
                (rs, rowNum) -> mapUser(rs),
                normalizeEmail(email));
        return rows.stream().findFirst();
    }

    void insert(UUID id, String username, String passwordHash) {
        insert(id, username, passwordHash, null, null);
    }

    void insert(UUID id, String username, String passwordHash, String email, String mailLocale) {
        jdbcTemplate.update(
                "INSERT INTO users (id, username, password_hash, email, mail_locale) VALUES (?, ?, ?, ?, ?)",
                id, username, passwordHash, normalizeEmail(email), mailLocale);
    }

    void bindEmail(UUID userId, String email, String mailLocale) {
        jdbcTemplate.update(
                "UPDATE users SET email = ?, mail_locale = ? WHERE id = ?",
                normalizeEmail(email), mailLocale, userId);
    }

    void markEmailVerified(UUID userId, OffsetDateTime verifiedAt) {
        jdbcTemplate.update(
                "UPDATE users SET email_verified_at = ? WHERE id = ?",
                verifiedAt, userId);
    }

    void updatePasswordHash(String username, String passwordHash) {
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE username = ?",
                passwordHash, username);
    }

    void updatePasswordHashById(UUID userId, String passwordHash) {
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE id = ?",
                passwordHash, userId);
    }

    private static String normalizeEmail(String email) {
        if (email == null) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static UserAccount mapUser(ResultSet rs) throws SQLException {
        return new UserAccount(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getString("email"),
                rs.getObject("email_verified_at", OffsetDateTime.class),
                rs.getString("mail_locale"));
    }
}
