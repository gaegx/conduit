package com.diploma.platform.platformapi.mail;

public final class MailMessages {

    private static final String VERIFICATION_SUBJECT_RU = "Подтвердите почту Conduit";
    private static final String VERIFICATION_SUBJECT_EN = "Confirm your Conduit email";
    private static final String APPROVAL_SUBJECT_RU = "Нужно согласование коннектора";
    private static final String APPROVAL_SUBJECT_EN = "Connector approval required";
    private static final String RESET_SUBJECT_RU = "Сброс пароля Conduit";
    private static final String RESET_SUBJECT_EN = "Reset your Conduit password";

    private MailMessages() {
    }

    public static String verification(String locale, String link) {
        String russian = "Подтвердите почту\n\nЧтобы подтвердить адрес электронной почты в Conduit, откройте ссылку:\n" + link;
        String english = "Confirm your email\n\nTo confirm your Conduit email address, open this link:\n" + link;
        return localizeBody(locale, russian, english);
    }

    public static String approval(String locale, String connectorName, int versionNumber, String link) {
        String russian = "Нужно согласование коннектора\n\nКоннектор " + connectorName + ", версия " + versionNumber
                + ", ожидает вашего решения.\nОткройте ссылку:\n" + link;
        String english = "Connector approval required\n\nConnector " + connectorName + " version " + versionNumber
                + " is waiting for your approval.\nOpen this link:\n" + link;
        return localizeBody(locale, russian, english);
    }

    public static String reset(String locale, String link) {
        String russian = "Сброс пароля\n\nЧтобы задать новый пароль в Conduit, откройте ссылку:\n" + link;
        String english = "Reset your password\n\nTo set a new Conduit password, open this link:\n" + link;
        return localizeBody(locale, russian, english);
    }

    public static String chatQuestion(String locale, String connectorName, String question, String link) {
        String russian = "Коннектор ждёт параметр\n\nКоннектор " + connectorName + " задал вопрос:\n" + question
                + "\nОткройте ссылку:\n" + link;
        String english = "Connector needs a parameter\n\nConnector " + connectorName + " asked:\n" + question
                + "\nOpen this link:\n" + link;
        return localizeBody(locale, russian, english);
    }

    public static String chatQuestionSubject(String locale) {
        return localizeSubject(locale, "Коннектор ждёт параметр", "Connector needs a parameter");
    }

    public static String resetSubject(String locale) {
        return localizeSubject(locale, RESET_SUBJECT_RU, RESET_SUBJECT_EN);
    }

    public static String verificationSubject(String locale) {
        return localizeSubject(locale, VERIFICATION_SUBJECT_RU, VERIFICATION_SUBJECT_EN);
    }

    public static String approvalSubject(String locale) {
        return localizeSubject(locale, APPROVAL_SUBJECT_RU, APPROVAL_SUBJECT_EN);
    }

    private static String localizeBody(String locale, String russian, String english) {
        if ("ru".equals(locale)) {
            return russian;
        }
        if ("en".equals(locale)) {
            return english;
        }
        return russian + "\n\n" + english;
    }

    private static String localizeSubject(String locale, String russian, String english) {
        if ("ru".equals(locale)) {
            return russian;
        }
        if ("en".equals(locale)) {
            return english;
        }
        return russian + " / " + english;
    }
}
