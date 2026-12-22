package com.diploma.platform.sandboxruntime.secret;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class CommandSecretDecryptorTest {

    private static final String DEDICATED = "dedicated-connector-secrets-key";
    private static final String JWT = "platform-api-dev-secret-32-bytes-minimum";
    private static final String PLAINTEXT = "ow-live-secret-value";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void decryptsEncV1ValuesUsingDedicatedKey() {
        CommandSecretDecryptor decryptor = new CommandSecretDecryptor(DEDICATED, JWT);
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", "enc:v1:" + encrypt(DEDICATED, PLAINTEXT));

        var decrypted = decryptor.decryptSecrets(secrets);

        assertThat(decrypted.path("OPENWEATHER_API_KEY").asText()).isEqualTo(PLAINTEXT);
        assertThat(decrypted.has("OPENWEATHER_API_KEY")).isTrue();
    }

    @Test
    void fallsBackToJwtSecretWhenDedicatedKeyIsBlank() {
        CommandSecretDecryptor decryptor = new CommandSecretDecryptor("", JWT);
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", "enc:v1:" + encrypt(JWT, PLAINTEXT));

        assertThat(decryptor.decryptSecrets(secrets).path("OPENWEATHER_API_KEY").asText())
                .isEqualTo(PLAINTEXT);
    }

    @Test
    void acceptsPlaintextValuesWithoutPrefixForBackwardCompatibility() {
        CommandSecretDecryptor decryptor = new CommandSecretDecryptor(DEDICATED, JWT);
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", PLAINTEXT);

        assertThat(decryptor.decryptSecrets(secrets).path("OPENWEATHER_API_KEY").asText())
                .isEqualTo(PLAINTEXT);
    }

    @Test
    void missingSecretsYieldEmptyObject() {
        CommandSecretDecryptor decryptor = new CommandSecretDecryptor(DEDICATED, JWT);

        assertThat(decryptor.decryptSecrets(null).isObject()).isTrue();
        assertThat(decryptor.decryptSecrets(null)).isEmpty();
    }

    private static String encrypt(String keyMaterial, String plaintext) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256")
                    .digest(keyMaterial.getBytes(StandardCharsets.UTF_8));
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(iv.length + ciphertext.length);
            buffer.put(iv);
            buffer.put(ciphertext);
            return Base64.getEncoder().encodeToString(buffer.array());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
