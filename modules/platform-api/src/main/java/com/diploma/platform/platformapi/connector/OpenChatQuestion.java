package com.diploma.platform.platformapi.connector;

import java.util.UUID;

record OpenChatQuestion(UUID messageId, UUID connectorId, String question) {
}
