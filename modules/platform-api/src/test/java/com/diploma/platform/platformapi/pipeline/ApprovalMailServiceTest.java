package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.diploma.platform.platformapi.mail.MailTransport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ApprovalMailServiceTest {

    @Mock
    private ApprovalNotificationRepository notifications;
    @Mock
    private ApprovalRecipientRepository recipients;
    @Mock
    private MailTransport mailTransport;

    private ApprovalMailService service;
    private final UUID executionId = UUID.randomUUID();
    private final UUID connectorId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ApprovalMailService(
                notifications,
                recipients,
                mailTransport,
                "https://conduit.gaegxh.tech");
    }

    @Test
    void sendsOneMailToVerifiedOwner() {
        when(notifications.claim(executionId)).thenReturn(true);
        when(recipients.find(executionId)).thenReturn(Optional.of(
                new ApprovalRecipient("owner@example.com", "en", "ExchangeRate", 4, connectorId)));

        service.notifyIfNeeded(executionId);

        verify(mailTransport).send(eq("owner@example.com"), any(), contains("/?connector=" + connectorId));
        verify(notifications).markSent(executionId);
    }

    @Test
    void secondSuccessfulClaimDoesNotSendAgain() {
        when(notifications.claim(executionId)).thenReturn(false);

        service.notifyIfNeeded(executionId);

        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void missingVerifiedEmailSendsNothing() {
        when(notifications.claim(executionId)).thenReturn(true);
        when(recipients.find(executionId)).thenReturn(Optional.empty());

        service.notifyIfNeeded(executionId);

        verify(mailTransport, never()).send(any(), any(), any());
        verify(notifications).markSkipped(executionId);
    }

    @Test
    void usesOwnerMailLocaleForSubjectAndBody() {
        when(notifications.claim(executionId)).thenReturn(true);
        when(recipients.find(executionId)).thenReturn(Optional.of(
                new ApprovalRecipient("owner@example.com", "ru", "ExchangeRate", 4, connectorId)));

        service.notifyIfNeeded(executionId);

        verify(mailTransport).send(
                eq("owner@example.com"),
                eq("Нужно согласование коннектора"),
                contains("https://conduit.gaegxh.tech/?connector=" + connectorId));
        verify(mailTransport).send(
                eq("owner@example.com"),
                eq("Нужно согласование коннектора"),
                contains("ExchangeRate"));
    }

    @Test
    void mailFailureMarksFailedAndDoesNotThrow() {
        when(notifications.claim(executionId)).thenReturn(true);
        when(recipients.find(executionId)).thenReturn(Optional.of(
                new ApprovalRecipient("owner@example.com", "en", "ExchangeRate", 4, connectorId)));
        doThrow(new RuntimeException("smtp down"))
                .when(mailTransport).send(any(), any(), any());

        assertThatCode(() -> service.notifyIfNeeded(executionId)).doesNotThrowAnyException();

        verify(notifications).markFailed(executionId);
        verify(notifications, never()).markSent(executionId);
    }

    @Test
    void retrySendsFailedAndStalePendingWaitingApprovals() {
        UUID failedId = UUID.randomUUID();
        UUID stalePendingId = UUID.randomUUID();
        when(notifications.findRetryableWaitingApprovals()).thenReturn(List.of(failedId, stalePendingId));
        when(notifications.claim(failedId)).thenReturn(true);
        when(notifications.claim(stalePendingId)).thenReturn(true);
        when(recipients.find(failedId)).thenReturn(Optional.of(
                new ApprovalRecipient("owner@example.com", "en", "ExchangeRate", 4, connectorId)));
        when(recipients.find(stalePendingId)).thenReturn(Optional.of(
                new ApprovalRecipient("owner@example.com", "en", "ExchangeRate", 4, connectorId)));

        service.retryWaitingApprovals();

        verify(notifications).claim(failedId);
        verify(notifications).claim(stalePendingId);
        verify(mailTransport, times(2)).send(eq("owner@example.com"), any(), contains("/?connector=" + connectorId));
        verify(notifications).markSent(failedId);
        verify(notifications).markSent(stalePendingId);
    }

    @Test
    void retryLeavesSentAndSkippedUntouched() {
        when(notifications.findRetryableWaitingApprovals()).thenReturn(List.of());

        service.retryWaitingApprovals();

        verify(notifications, never()).claim(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }
}
