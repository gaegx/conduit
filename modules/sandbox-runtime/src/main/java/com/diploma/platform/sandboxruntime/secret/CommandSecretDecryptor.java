package com.diploma.platform.sandboxruntime.secret;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CommandSecretDecryptor {

    static final String BUS_PREFIX = "enc:v1:";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;

    private final SecretKey key;
    private final ObjectMapper objectMapper;

    @Autowired
    public CommandSecretDecryptor(
            @Value("${app.connector-secrets.key:}") String dedicatedKey,
            @Value("${app.jwt.secret:platform-api-dev-secret-32-bytes-minimum}") String jwtSecret,
            ObjectMapper objectMapper) {
        this.key = new SecretKeySpec(sha256(resolveKey(dedicatedKey, jwtSecret)), "AES");
        this.objectMapper = objectMapper;
    }

    CommandSecretDecryptor(String dedicatedKey, String jwtSecret) {
        this(dedicatedKey, jwtSecret, new ObjectMapper());
    }

    public JsonNode decryptSecrets(JsonNode secrets) {
        ObjectNode decrypted = objectMapper.createObjectNode();
        if (secrets == null || secrets.isNull() || secrets.isMissingNode() || !secrets.isObject()) {
            return decrypted;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = secrets.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            JsonNode value = entry.getValue();
            if (value == null || value.isNull()) {
                continue;
            }
            decrypted.put(entry.getKey(), decryptValue(value.asText()));
        }
        return decrypted;
    }

    String decryptValue(String value) {
        if (value == null || !value.startsWith(BUS_PREFIX)) {
            return value;
        }
        return decrypt(value.substring(BUS_PREFIX.length()));
    }

    private String decrypt(String stored) {
        try {
            byte[] packed = Base64.getDecoder().decode(stored);
            if (packed.length <= IV_BYTES) {
                throw new IllegalStateException("Command connector secret is truncated");
            }
            byte[] iv = new byte[IV_BYTES];
            byte[] ciphertext = new byte[packed.length - IV_BYTES];
            System.arraycopy(packed, 0, iv, 0, IV_BYTES);
            System.arraycopy(packed, IV_BYTES, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Failed to decrypt command connector secret", e);
        }
    }

    static String resolveKey(String dedicatedKey, String jwtSecret) {
        if (dedicatedKey != null && !dedicatedKey.isBlank()) {
            return dedicatedKey;
        }
        return jwtSecret;
    }

    private static byte[] sha256(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is required for connector secret decryption", e);
        }
    }
}
