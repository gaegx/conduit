package com.diploma.platform.platformapi.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static final String DEDICATED = "dedicated-connector-secrets-key";
    private static final String JWT = "platform-api-dev-secret-32-bytes-minimum";
    private static final String PLAINTEXT = "ow-live-secret-value";

    @Test
    void usesDedicatedKeyWhenConfigured() {
        SecretCipher dedicated = new SecretCipher(DEDICATED, JWT);
        SecretCipher jwtOnly = new SecretCipher("", JWT);

        String ciphertext = dedicated.encrypt(PLAINTEXT);

        assertThat(dedicated.decrypt(ciphertext)).isEqualTo(PLAINTEXT);
        assertThatThrownBy(() -> jwtOnly.decrypt(ciphertext))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void fallsBackToJwtSecretWhenDedicatedKeyIsBlank() {
        SecretCipher fallback = new SecretCipher("  ", JWT);
        SecretCipher jwt = new SecretCipher(null, JWT);

        String ciphertext = fallback.encrypt(PLAINTEXT);

        assertThat(jwt.decrypt(ciphertext)).isEqualTo(PLAINTEXT);
    }

    @Test
    void encryptForBusPrefixesCiphertextAndStaysIdempotent() {
        SecretCipher cipher = new SecretCipher(DEDICATED, JWT);

        String once = cipher.encryptForBus(PLAINTEXT);
        String twice = cipher.encryptForBus(once);

        assertThat(once).startsWith("enc:v1:");
        assertThat(once).doesNotContain(PLAINTEXT);
        assertThat(twice).isEqualTo(once);
        assertThat(cipher.decrypt(once.substring("enc:v1:".length()))).isEqualTo(PLAINTEXT);
    }
}
