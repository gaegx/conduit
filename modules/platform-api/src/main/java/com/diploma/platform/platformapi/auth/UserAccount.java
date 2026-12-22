package com.diploma.platform.platformapi.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

record UserAccount(
        UUID id,
        String username,
        String passwordHash,
        String email,
        OffsetDateTime emailVerifiedAt,
        String mailLocale) {
}
