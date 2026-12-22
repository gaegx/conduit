package com.diploma.platform.platformapi.secret;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class SecretInjectingCommandPublisher implements CommandPublisher {

    private final CommandPublisher delegate;
    private final SecretService secretService;
    private final ObjectMapper objectMapper;
    private final SecretCipher cipher;

    public SecretInjectingCommandPublisher(
            CommandPublisher delegate,
            SecretService secretService,
            ObjectMapper objectMapper,
            SecretCipher cipher) {
        this.delegate = delegate;
        this.secretService = secretService;
        this.objectMapper = objectMapper;
        this.cipher = cipher;
    }

    @Override
    public void publish(EventEnvelope envelope) {
        if (!injectsSecrets(envelope.type())) {
            delegate.publish(envelope);
            return;
        }
        ObjectNode payload = copyPayload(envelope.payload());
        ObjectNode secretNode = existingSecrets(payload);
        UUID connectorId = parseConnectorId(envelope.connectorId());
        if (connectorId != null) {
            secretService.valuesFor(connectorId).forEach(secretNode::put);
        }
        encryptSecretValues(secretNode);
        if (secretNode.isEmpty() && connectorId == null) {
            delegate.publish(envelope);
            return;
        }
        payload.set("secrets", secretNode);
        delegate.publish(new EventEnvelope(
                envelope.eventId(),
                envelope.type(),
                envelope.connectorId(),
                envelope.executionId(),
                envelope.versionId(),
                envelope.stage(),
                envelope.ts(),
                payload));
    }

    private static boolean injectsSecrets(EventType type) {
        return type == EventType.SANDBOX_START || type == EventType.DEPLOY || type == EventType.ROLLBACK;
    }

    private static UUID parseConnectorId(String connectorId) {
        if (connectorId == null || connectorId.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(connectorId);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private ObjectNode existingSecrets(ObjectNode payload) {
        JsonNode secrets = payload.get("secrets");
        if (secrets != null && secrets.isObject()) {
            return secrets.deepCopy();
        }
        return objectMapper.createObjectNode();
    }

    private void encryptSecretValues(ObjectNode secretNode) {
        Iterator<Map.Entry<String, JsonNode>> fields = secretNode.fields();
        ObjectNode encrypted = objectMapper.createObjectNode();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            JsonNode value = entry.getValue();
            if (value == null || value.isNull()) {
                continue;
            }
            encrypted.put(entry.getKey(), cipher.encryptForBus(value.asText()));
        }
        secretNode.removeAll();
        secretNode.setAll(encrypted);
    }

    private ObjectNode copyPayload(JsonNode payload) {
        if (payload != null && payload.isObject()) {
            return payload.deepCopy();
        }
        return objectMapper.createObjectNode();
    }
}
