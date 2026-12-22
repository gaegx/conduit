package com.diploma.platform.platformapi.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SecretInjectingCommandPublisherTest {

    private static final String PLAINTEXT = "injected-key";
    private static final String PREFIX = "enc:v1:";

    @Mock
    private CommandPublisher delegate;

    @Mock
    private SecretService secretService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SecretCipher cipher =
            new SecretCipher("dedicated-connector-secrets-key", "platform-api-dev-secret-32-bytes-minimum");
    private SecretInjectingCommandPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new SecretInjectingCommandPublisher(delegate, secretService, objectMapper, cipher);
    }

    @Test
    void sandboxStartCommandReceivesEncryptedConnectorSecrets() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of("OPENWEATHER_API_KEY", PLAINTEXT));

        publisher.publish(command(EventType.SANDBOX_START, connectorId, PipelineStageName.SANDBOX));

        assertEncryptedSecret(capturePublished(), "OPENWEATHER_API_KEY", PLAINTEXT);
    }

    @Test
    void deployCommandReceivesEncryptedConnectorSecrets() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of("OPENWEATHER_API_KEY", PLAINTEXT));

        publisher.publish(command(EventType.DEPLOY, connectorId, PipelineStageName.DEPLOY));

        assertEncryptedSecret(capturePublished(), "OPENWEATHER_API_KEY", PLAINTEXT);
    }

    @Test
    void rollbackCommandReceivesEncryptedConnectorSecrets() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of("OPENWEATHER_API_KEY", PLAINTEXT));

        publisher.publish(command(EventType.ROLLBACK, connectorId, PipelineStageName.DEPLOY));

        assertEncryptedSecret(capturePublished(), "OPENWEATHER_API_KEY", PLAINTEXT);
    }

    @Test
    void deployCommandEncryptsSecretsAlreadySetByDeployService() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of());
        EventEnvelope deploy = command(EventType.DEPLOY, connectorId, PipelineStageName.DEPLOY);
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", "from-deploy-service");
        ((ObjectNode) deploy.payload()).set("secrets", secrets);

        publisher.publish(deploy);

        EventEnvelope published = capturePublished();
        assertThat(published.payload().toString()).doesNotContain("from-deploy-service");
        assertEncryptedSecret(published, "OPENWEATHER_API_KEY", "from-deploy-service");
    }

    @Test
    void alreadyEncryptedSecretValuesAreNotEncryptedTwice() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of());
        String alreadyEncrypted = cipher.encryptForBus(PLAINTEXT);
        EventEnvelope deploy = command(EventType.DEPLOY, connectorId, PipelineStageName.DEPLOY);
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", alreadyEncrypted);
        ((ObjectNode) deploy.payload()).set("secrets", secrets);

        publisher.publish(deploy);

        assertThat(capturePublished().payload().path("secrets").path("OPENWEATHER_API_KEY").asText())
                .isEqualTo(alreadyEncrypted);
    }

    @Test
    void secretRefsStayPlaintextKeys() {
        UUID connectorId = UUID.randomUUID();
        when(secretService.valuesFor(connectorId)).thenReturn(Map.of("OPENWEATHER_API_KEY", PLAINTEXT));

        publisher.publish(command(EventType.SANDBOX_START, connectorId, PipelineStageName.SANDBOX));

        assertThat(capturePublished().payload().path("secrets").has("OPENWEATHER_API_KEY")).isTrue();
    }

    @Test
    void stopCommandIsPublishedUnchanged() {
        UUID connectorId = UUID.randomUUID();
        EventEnvelope stop = command(EventType.STOP, connectorId, PipelineStageName.RUNNING);

        publisher.publish(stop);

        verify(delegate).publish(stop);
    }

    private EventEnvelope capturePublished() {
        ArgumentCaptor<EventEnvelope> published = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(delegate).publish(published.capture());
        return published.getValue();
    }

    private void assertEncryptedSecret(EventEnvelope published, String ref, String plaintext) {
        String wire = published.payload().path("secrets").path(ref).asText();
        assertThat(wire).startsWith(PREFIX);
        assertThat(wire).isNotEqualTo(plaintext);
        assertThat(published.payload().toString()).doesNotContain(plaintext);
        assertThat(cipher.decrypt(wire.substring(PREFIX.length()))).isEqualTo(plaintext);
    }

    private EventEnvelope command(EventType type, UUID connectorId, PipelineStageName stage) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("connectorId", connectorId.toString());
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                connectorId.toString(),
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                stage,
                Instant.now(),
                payload);
    }
}
