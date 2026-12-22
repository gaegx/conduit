package com.diploma.platform.sandboxruntime.docker;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.diploma.platform.sandboxruntime.secret.CommandSecretDecryptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.dockerjava.api.DockerClient;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class DockerSandboxExecutorBuildEnvTest {

    private static final String DEDICATED = "dedicated-connector-secrets-key";
    private static final String JWT = "platform-api-dev-secret-32-bytes-minimum";
    private static final String PLAINTEXT = "ow-live-secret-value";

    @Test
    void buildEnvDecryptsEncV1CommandSecretsBeforeInjectingContainerEnv() {
        ObjectMapper objectMapper = new ObjectMapper();
        CommandSecretDecryptor decryptor = new CommandSecretDecryptor(DEDICATED, JWT, objectMapper);
        DockerSandboxExecutor executor = new DockerSandboxExecutor(
                Mockito.mock(DockerClient.class),
                objectMapper,
                "busybox:1.36",
                536_870_912L,
                50_000L,
                5L,
                decryptor);

        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", "enc:v1:" + encrypt(DEDICATED, PLAINTEXT));

        SandboxSpec spec = new SandboxSpec(
                "connector-1",
                "execution-1",
                "version-1",
                "SANDBOX",
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                Duration.ofMinutes(30),
                null,
                null,
                secrets);

        assertThat(executor.buildEnv(spec)).contains("SECRET_OPENWEATHER_API_KEY=" + PLAINTEXT);
        assertThat(executor.buildEnv(spec)).noneMatch(entry -> entry.contains("enc:v1:"));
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
