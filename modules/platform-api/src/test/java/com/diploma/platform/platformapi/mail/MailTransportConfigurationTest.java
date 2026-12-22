package com.diploma.platform.platformapi.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;

class MailTransportConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
            .withUserConfiguration(LoggingMailTransport.class, SmtpMailTransport.class)
            .withBean(JavaMailSender.class, () -> mock(JavaMailSender.class))
            .withPropertyValues("app.mail.from=Conduit <conduit@gaegxh.tech>");

    @Test
    void loggingTransportIsTheBeanWhenMailIsDisabled() {
        contextRunner
                .withPropertyValues("app.mail.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(MailTransport.class);
                    assertThat(context.getBean(MailTransport.class)).isInstanceOf(LoggingMailTransport.class);
                    assertThat(context).doesNotHaveBean(SmtpMailTransport.class);
                });
    }

    @Test
    void smtpTransportIsTheBeanWhenMailIsEnabled() {
        contextRunner
                .withPropertyValues("app.mail.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(MailTransport.class);
                    assertThat(context.getBean(MailTransport.class)).isInstanceOf(SmtpMailTransport.class);
                    assertThat(context).doesNotHaveBean(LoggingMailTransport.class);
                });
    }
}
