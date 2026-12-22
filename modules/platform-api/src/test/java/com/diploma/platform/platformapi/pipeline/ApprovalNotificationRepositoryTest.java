package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@ExtendWith(MockitoExtension.class)
class ApprovalNotificationRepositoryTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private ApprovalNotificationRepository repository;
    private final UUID executionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        repository = new ApprovalNotificationRepository(jdbcTemplate);
    }

    @Test
    void firstInsertClaimsWithoutThrowing() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(1);

        assertThat(repository.claim(executionId)).isTrue();

        verify(jdbcTemplate, never()).query(anyString(), any(RowMapper.class), any());
    }

    @Test
    void sentStatusDoesNotClaimAgain() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(0);
        when(jdbcTemplate.query(contains("SELECT status"), any(RowMapper.class), eq(executionId)))
                .thenReturn(List.of("SENT"));

        assertThat(repository.claim(executionId)).isFalse();

        verify(jdbcTemplate, never()).update(contains("UPDATE"), eq(executionId));
    }

    @Test
    void skippedStatusDoesNotClaimAgain() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(0);
        when(jdbcTemplate.query(contains("SELECT status"), any(RowMapper.class), eq(executionId)))
                .thenReturn(List.of("SKIPPED"));

        assertThat(repository.claim(executionId)).isFalse();
    }

    @Test
    void failedStatusIsClaimableAgain() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(0);
        when(jdbcTemplate.query(contains("SELECT status"), any(RowMapper.class), eq(executionId)))
                .thenReturn(List.of("FAILED"));
        when(jdbcTemplate.update(contains("status = 'FAILED'"), eq(executionId))).thenReturn(1);

        assertThat(repository.claim(executionId)).isTrue();
    }

    @Test
    void freshPendingDoesNotClaimAgain() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(0);
        when(jdbcTemplate.query(contains("SELECT status"), any(RowMapper.class), eq(executionId)))
                .thenReturn(List.of("PENDING"));
        when(jdbcTemplate.update(contains("2 minutes"), eq(executionId))).thenReturn(0);

        assertThat(repository.claim(executionId)).isFalse();
    }

    @Test
    void stalePendingIsClaimableAfterLease() {
        when(jdbcTemplate.update(contains("ON CONFLICT"), eq(executionId))).thenReturn(0);
        when(jdbcTemplate.query(contains("SELECT status"), any(RowMapper.class), eq(executionId)))
                .thenReturn(List.of("PENDING"));
        when(jdbcTemplate.update(contains("2 minutes"), eq(executionId))).thenReturn(1);

        assertThat(repository.claim(executionId)).isTrue();
    }

    @Test
    void claimInsertUsesOnConflictDoNothing() {
        when(jdbcTemplate.update(anyString(), eq(executionId))).thenReturn(1);

        repository.claim(executionId);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sql.capture(), eq(executionId));
        assertThat(sql.getValue()).containsIgnoringCase("ON CONFLICT");
        assertThat(sql.getValue()).containsIgnoringCase("DO NOTHING");
    }

    @Test
    void findsFailedAndStalePendingWaitingApprovals() {
        when(jdbcTemplate.query(contains("WAITING_APPROVAL"), any(RowMapper.class)))
                .thenReturn(List.of(executionId));

        assertThat(repository.findRetryableWaitingApprovals()).containsExactly(executionId);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class));
        assertThat(sql.getValue()).contains("FAILED");
        assertThat(sql.getValue()).contains("PENDING");
        assertThat(sql.getValue()).contains("2 minutes");
        assertThat(sql.getValue()).doesNotContain("SENT");
        assertThat(sql.getValue()).doesNotContain("SKIPPED");
    }
}
