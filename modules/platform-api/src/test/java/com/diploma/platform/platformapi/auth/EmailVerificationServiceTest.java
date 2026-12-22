package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.startsWith;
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
class EmailVerificationServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private EmailVerificationService service;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new EmailVerificationService(jdbc);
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
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void blankTokenIsRejected() {
        assertThatThrownBy(() -> service.consume(" "))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThatThrownBy(() -> service.consume(null))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
