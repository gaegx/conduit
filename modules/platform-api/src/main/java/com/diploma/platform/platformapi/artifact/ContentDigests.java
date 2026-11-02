package com.diploma.platform.platformapi.artifact;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class ContentDigests {

    private ContentDigests() {
    }

    public static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public static String sha256Utf8(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    public static void verify(String expectedDigest, byte[] bytes) {
        String actual = sha256(bytes);
        if (expectedDigest == null || expectedDigest.isBlank()) {
            throw new IllegalArgumentException("contentDigest is required");
        }
        if (expectedDigest.startsWith("sha256:legacy")) {
            throw new IllegalArgumentException("Legacy connector version has no verified digest; recreate connector");
        }
        if (!expectedDigest.equals(actual)) {
            throw new IllegalArgumentException(
                    "Artifact digest mismatch: expected " + expectedDigest + " but got " + actual);
        }
    }
}
