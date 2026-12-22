package com.diploma.platform.platformapi.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
class SmtpMailTransportTest {

    @Mock
    private JavaMailSender mailSender;

    @Test
    void sendsFromConfiguredAddressWithoutUsernameOrPassword() {
        SmtpMailTransport transport = new SmtpMailTransport(mailSender, "Conduit <conduit@gaegxh.tech>");

        transport.send("alice@example.com", "Confirm your Conduit email", "body text");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        SimpleMailMessage message = captor.getValue();
        assertThat(message.getFrom()).isEqualTo("Conduit <conduit@gaegxh.tech>");
        assertThat(message.getTo()).containsExactly("alice@example.com");
        assertThat(message.getSubject()).isEqualTo("Confirm your Conduit email");
        assertThat(message.getText()).isEqualTo("body text");
    }
}
