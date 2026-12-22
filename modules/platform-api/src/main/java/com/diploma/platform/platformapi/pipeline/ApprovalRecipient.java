package com.diploma.platform.platformapi.pipeline;

import java.util.UUID;

record ApprovalRecipient(
        String email,
        String mailLocale,
        String connectorName,
        int versionNumber,
        UUID connectorId) {
}
