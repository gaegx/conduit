package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private PasswordResetService service;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(jdbc);
    }

    @Test
    void secondUseOfTheSameTokenFails() {
        when(jdbc.update(contains("user_id"), any(UUID.class))).thenReturn(1);
        when(jdbc.update(startsWith("INSERT"), any(UUID.class), any(UUID.class), anyString(), any(OffsetDateTime.class)))
                .thenReturn(1);
        when(jdbc.query(contains("RETURNING user_id"), any(RowMapper.class), anyString()))
                .thenReturn(List.of(userId), List.of());

        String raw = service.issue(userId);
        service.consume(raw);
        assertThatThrownBy(() -> service.consume(raw))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void blankTokenIsRejected() {
        assertThatThrownBy(() -> service.consume(" "))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void countsARequestWhenUnderTheLimit() {
        when(jdbc.queryForObject(contains("password_reset_sends"), eq(Integer.class), eq("alice@example.com"), eq("1 minute")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("password_reset_sends"), eq(Integer.class), eq("alice@example.com"), eq("1 hour")))
                .thenReturn(0);

        assertThat(service.tryCount("alice@example.com")).isTrue();
        verify(jdbc).update(startsWith("INSERT INTO password_reset_sends"), any(UUID.class), eq("alice@example.com"));
    }

    @Test
    void refusesASecondRequestInsideOneMinute() {
        when(jdbc.queryForObject(contains("password_reset_sends"), eq(Integer.class), eq("alice@example.com"), eq("1 minute")))
                .thenReturn(1);

        assertThat(service.tryCount("alice@example.com")).isFalse();
        verify(jdbc, never()).update(startsWith("INSERT INTO password_reset_sends"), any(UUID.class), eq("alice@example.com"));
    }
}
