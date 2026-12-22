package com.diploma.platform.platformapi.connector;

import java.util.Optional;
import java.util.UUID;

import com.diploma.platform.platformapi.mail.MailMessages;
import com.diploma.platform.platformapi.mail.MailTransport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class ChatQuestionMailService {

    private static final Logger log = LoggerFactory.getLogger(ChatQuestionMailService.class);

    private final ChatQuestionNotificationRepository notifications;
    private final ChatQuestionRecipientRepository recipients;
    private final MailTransport mailTransport;
    private final String publicUrl;

    ChatQuestionMailService(
            ChatQuestionNotificationRepository notifications,
            ChatQuestionRecipientRepository recipients,
            MailTransport mailTransport,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl) {
        this.notifications = notifications;
        this.recipients = recipients;
        this.mailTransport = mailTransport;
        this.publicUrl = publicUrl;
    }

    void notifyIfNeeded(UUID connectorId, UUID messageId, String question) {
        try {
            if (!notifications.claim(messageId)) {
                return;
            }
            Optional<ChatQuestionRecipient> found = recipients.find(connectorId);
            if (found.isEmpty()) {
                log.info("Skipping chat question mail for connector {}: owner has no verified email", connectorId);
                notifications.markSkipped(messageId);
                return;
            }
            ChatQuestionRecipient recipient = found.get();
            String link = publicUrl + "/?connector=" + recipient.connectorId();
            mailTransport.send(
                    recipient.email(),
                    MailMessages.chatQuestionSubject(recipient.mailLocale()),
                    MailMessages.chatQuestion(recipient.mailLocale(), recipient.connectorName(), question, link));
            notifications.markSent(messageId);
        } catch (RuntimeException ex) {
            log.warn("Chat question mail failed for message {}", messageId, ex);
            try {
                notifications.markFailed(messageId);
            } catch (RuntimeException markEx) {
                log.warn("Could not record chat question mail failure for message {}", messageId, markEx);
            }
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void retryOpenQuestions() {
        try {
            for (OpenChatQuestion question : notifications.findRetryableOpenQuestions()) {
                notifyIfNeeded(question.connectorId(), question.messageId(), question.question());
            }
        } catch (RuntimeException ex) {
            log.warn("Chat question mail retry failed", ex);
        }
    }
}
