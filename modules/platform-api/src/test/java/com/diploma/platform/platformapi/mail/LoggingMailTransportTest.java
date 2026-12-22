package com.diploma.platform.platformapi.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class LoggingMailTransportTest {

    @Test
    void disabledTransportThrowsInsteadOfReportingSuccess() {
        LoggingMailTransport transport = new LoggingMailTransport();

        assertThatThrownBy(() -> transport.send("alice@example.com", "Confirm your email", "body"))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void disabledTransportLogsRecipientAndSubjectWithoutBodyOrToken() {
        Logger logger = (Logger) LoggerFactory.getLogger(LoggingMailTransport.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            LoggingMailTransport transport = new LoggingMailTransport();
            assertThatThrownBy(() -> transport.send(
                    "alice@example.com",
                    "Confirm your Conduit email",
                    "https://conduit.gaegxh.tech/verify?token=secret-token"))
                    .isInstanceOf(RuntimeException.class);

            String joined = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + right);
            assertThat(joined).contains("alice@example.com");
            assertThat(joined).contains("Confirm your Conduit email");
            assertThat(joined).doesNotContain("secret-token");
            assertThat(joined).doesNotContain("https://conduit.gaegxh.tech/verify");
        } finally {
            logger.detachAppender(appender);
        }
    }
}

