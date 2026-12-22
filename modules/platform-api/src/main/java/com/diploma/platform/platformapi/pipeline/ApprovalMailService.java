package com.diploma.platform.platformapi.pipeline;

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
class ApprovalMailService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalMailService.class);

    private final ApprovalNotificationRepository notifications;
    private final ApprovalRecipientRepository recipients;
    private final MailTransport mailTransport;
    private final String publicUrl;

    ApprovalMailService(
            ApprovalNotificationRepository notifications,
            ApprovalRecipientRepository recipients,
            MailTransport mailTransport,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl) {
        this.notifications = notifications;
        this.recipients = recipients;
        this.mailTransport = mailTransport;
        this.publicUrl = publicUrl;
    }

    void notifyIfNeeded(UUID executionId) {
        try {
            if (!notifications.claim(executionId)) {
                return;
            }
            Optional<ApprovalRecipient> found = recipients.find(executionId);
            if (found.isEmpty()) {
                log.info("Skipping approval mail for execution {}: owner has no verified email", executionId);
                notifications.markSkipped(executionId);
                return;
            }
            ApprovalRecipient recipient = found.get();
            String link = publicUrl + "/?connector=" + recipient.connectorId();
            mailTransport.send(
                    recipient.email(),
                    MailMessages.approvalSubject(recipient.mailLocale()),
                    MailMessages.approval(
                            recipient.mailLocale(),
                            recipient.connectorName(),
                            recipient.versionNumber(),
                            link));
            notifications.markSent(executionId);
        } catch (RuntimeException ex) {
            log.warn("Approval mail failed for execution {}", executionId, ex);
            try {
                notifications.markFailed(executionId);
            } catch (RuntimeException markEx) {
                log.warn("Could not record approval mail failure for execution {}", executionId, markEx);
            }
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void retryWaitingApprovals() {
        try {
            for (UUID executionId : notifications.findRetryableWaitingApprovals()) {
                notifyIfNeeded(executionId);
            }
        } catch (RuntimeException ex) {
            log.warn("Approval mail retry failed", ex);
        }
    }
}
