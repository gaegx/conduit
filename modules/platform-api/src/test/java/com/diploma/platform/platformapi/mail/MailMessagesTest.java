package com.diploma.platform.platformapi.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MailMessagesTest {

    @Test
    void russianVerificationContainsOnlyRussianAndTheLink() {
        String body = MailMessages.verification("ru", "https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).contains("Подтвердите почту");
        assertThat(body).contains("https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).doesNotContain("Confirm your email");
    }

    @Test
    void unknownLocaleIncludesBothLanguages() {
        String body = MailMessages.verification(null, "https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).contains("Подтвердите почту");
        assertThat(body).contains("Confirm your email");
    }

    @Test
    void approvalMailNamesTheConnectorVersionAndLink() {
        String body = MailMessages.approval("en", "ExchangeRate", 4, "https://conduit.gaegxh.tech/?connector=abc");
        assertThat(body).contains("ExchangeRate");
        assertThat(body).contains("4");
        assertThat(body).contains("https://conduit.gaegxh.tech/?connector=abc");
    }

    @Test
    void englishVerificationContainsOnlyEnglishAndTheLink() {
        String body = MailMessages.verification("en", "https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).contains("Confirm your email");
        assertThat(body).contains("https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).doesNotContain("Подтвердите почту");
    }

    @Test
    void unknownLocalePutsRussianThenBlankLineThenEnglish() {
        String body = MailMessages.verification(null, "https://conduit.gaegxh.tech/verify?token=abc");
        assertThat(body).contains("Подтвердите почту");
        assertThat(body).contains("\n\n");
        assertThat(body.indexOf("Подтвердите почту")).isLessThan(body.indexOf("Confirm your email"));
    }

    @Test
    void verificationSubjectsFollowLocale() {
        assertThat(MailMessages.verificationSubject("ru")).isEqualTo("Подтвердите почту Conduit");
        assertThat(MailMessages.verificationSubject("en")).isEqualTo("Confirm your Conduit email");
        String bilingual = MailMessages.verificationSubject(null);
        assertThat(bilingual).contains("Подтвердите почту Conduit");
        assertThat(bilingual).contains("Confirm your Conduit email");
    }

    @Test
    void approvalSubjectsFollowLocale() {
        assertThat(MailMessages.approvalSubject("ru")).isEqualTo("Нужно согласование коннектора");
        assertThat(MailMessages.approvalSubject("en")).isEqualTo("Connector approval required");
        String bilingual = MailMessages.approvalSubject("de");
        assertThat(bilingual).contains("Нужно согласование коннектора");
        assertThat(bilingual).contains("Connector approval required");
    }

    @Test
    void resetMailFollowsRequestLocaleAndContainsTheLink() {
        String link = "https://conduit.gaegxh.tech/reset?token=abc";
        assertThat(MailMessages.resetSubject("ru")).isEqualTo("Сброс пароля Conduit");
        assertThat(MailMessages.resetSubject("en")).isEqualTo("Reset your Conduit password");
        assertThat(MailMessages.reset("ru", link)).contains("Сброс пароля").contains(link).doesNotContain("Reset your password");
        assertThat(MailMessages.reset("en", link)).contains("Reset your password").contains(link).doesNotContain("Сброс пароля");
        String bilingual = MailMessages.reset(null, link);
        assertThat(bilingual).contains("Сброс пароля").contains("Reset your password").contains(link);
        assertThat(MailMessages.resetSubject("de")).contains("Сброс пароля Conduit").contains("Reset your Conduit password");
    }

    @Test
    void chatQuestionMailNamesTheConnectorQuestionAndLink() {
        String link = "https://conduit.gaegxh.tech/?connector=abc";
        assertThat(MailMessages.chatQuestionSubject("ru")).isEqualTo("Коннектор ждёт параметр");
        assertThat(MailMessages.chatQuestionSubject("en")).isEqualTo("Connector needs a parameter");
        assertThat(MailMessages.chatQuestion("en", "Rates", "Which value should base_code use?", link))
                .contains("Rates")
                .contains("Which value should base_code use?")
                .contains(link)
                .doesNotContain("Коннектор ждёт параметр");
        assertThat(MailMessages.chatQuestion("ru", "Rates", "Which value should base_code use?", link))
                .contains("Коннектор ждёт параметр")
                .doesNotContain("Connector needs a parameter");
    }

    @Test
    void russianApprovalIsRussianAndNamesTheConnector() {
        String body = MailMessages.approval("ru", "ExchangeRate", 4, "https://conduit.gaegxh.tech/?connector=abc");
        assertThat(body).contains("ExchangeRate");
        assertThat(body).contains("4");
        assertThat(body).contains("https://conduit.gaegxh.tech/?connector=abc");
        assertThat(body).contains("Нужно согласование коннектора");
        assertThat(body).doesNotContain("Connector approval required");
    }
}
