package com.diploma.platform.platformapi.connector;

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
class ChatQuestionMailServiceTest {

    @Mock
    private ChatQuestionNotificationRepository notifications;
    @Mock
    private ChatQuestionRecipientRepository recipients;
    @Mock
    private MailTransport mailTransport;

    private ChatQuestionMailService service;
    private final UUID messageId = UUID.randomUUID();
    private final UUID connectorId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ChatQuestionMailService(
                notifications,
                recipients,
                mailTransport,
                "https://conduit.gaegxh.tech");
    }

    @Test
    void sendsOneMailToVerifiedOwner() {
        when(notifications.claim(messageId)).thenReturn(true);
        when(recipients.find(connectorId)).thenReturn(Optional.of(
                new ChatQuestionRecipient("owner@example.com", "en", "Rates", connectorId)));

        service.notifyIfNeeded(connectorId, messageId, "Which value should base_code use?");

        verify(mailTransport).send(
                eq("owner@example.com"),
                eq("Connector needs a parameter"),
                contains("/?connector=" + connectorId));
        verify(mailTransport).send(
                eq("owner@example.com"),
                eq("Connector needs a parameter"),
                contains("Which value should base_code use?"));
        verify(notifications).markSent(messageId);
    }

    @Test
    void secondSuccessfulClaimDoesNotSendAgain() {
        when(notifications.claim(messageId)).thenReturn(false);

        service.notifyIfNeeded(connectorId, messageId, "Which value should base_code use?");

        verify(mailTransport, never()).send(any(), any(), any());
    }

    @Test
    void missingVerifiedEmailSendsNothing() {
        when(notifications.claim(messageId)).thenReturn(true);
        when(recipients.find(connectorId)).thenReturn(Optional.empty());

        service.notifyIfNeeded(connectorId, messageId, "Which value should base_code use?");

        verify(mailTransport, never()).send(any(), any(), any());
        verify(notifications).markSkipped(messageId);
    }

    @Test
    void mailFailureMarksFailedAndDoesNotThrow() {
        when(notifications.claim(messageId)).thenReturn(true);
        when(recipients.find(connectorId)).thenReturn(Optional.of(
                new ChatQuestionRecipient("owner@example.com", "en", "Rates", connectorId)));
        doThrow(new RuntimeException("smtp down")).when(mailTransport).send(any(), any(), any());

        assertThatCode(() -> service.notifyIfNeeded(connectorId, messageId, "Which value should base_code use?"))
                .doesNotThrowAnyException();

        verify(notifications).markFailed(messageId);
        verify(notifications, never()).markSent(messageId);
    }

    @Test
    void retrySendsFailedOpenQuestions() {
        UUID failedId = UUID.randomUUID();
        when(notifications.findRetryableOpenQuestions()).thenReturn(List.of(
                new OpenChatQuestion(failedId, connectorId, "Which value should base_code use?")));
        when(notifications.claim(failedId)).thenReturn(true);
        when(recipients.find(connectorId)).thenReturn(Optional.of(
                new ChatQuestionRecipient("owner@example.com", "en", "Rates", connectorId)));

        service.retryOpenQuestions();

        verify(mailTransport, times(1)).send(eq("owner@example.com"), any(), contains("/?connector=" + connectorId));
        verify(notifications).markSent(failedId);
    }

    @Test
    void retryLeavesClosedQuestionsUntouched() {
        when(notifications.findRetryableOpenQuestions()).thenReturn(List.of());

        service.retryOpenQuestions();

        verify(notifications, never()).claim(any());
        verify(mailTransport, never()).send(any(), any(), any());
    }
}
