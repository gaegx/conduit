package com.diploma.platform.platformapi.mail;

public interface MailTransport {

    void send(String to, String subject, String body);
}
