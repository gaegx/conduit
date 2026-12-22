package com.diploma.platform.platformapi.connector;

import java.util.UUID;

record ChatQuestionRecipient(String email, String mailLocale, String connectorName, UUID connectorId) {
}
