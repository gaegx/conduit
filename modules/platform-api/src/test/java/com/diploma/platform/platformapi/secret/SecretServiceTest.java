package com.diploma.platform.platformapi.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class SecretServiceTest {

    private static final String PLAINTEXT = "ow-live-secret-value";

    @Mock
    private SecretRepository repository;

    private final SecretCipher cipher = new SecretCipher("", "platform-api-dev-secret-32-bytes-minimum");
    private final ObjectMapper objectMapper = new ObjectMapper();
    private SecretService service;

    @BeforeEach
    void setUp() {
        service = new SecretService(repository, cipher);
    }

    @Test
    void listRefsNeverReturnsSecretValues() throws Exception {
        UUID connectorId = UUID.randomUUID();
        when(repository.connectorExists(connectorId)).thenReturn(true);
        when(repository.findRefs(connectorId)).thenReturn(List.of("OPENWEATHER_API_KEY"));

        List<String> refs = service.listRefs(connectorId);

        assertThat(refs).containsExactly("OPENWEATHER_API_KEY");
        String json = objectMapper.writeValueAsString(new SecretRefsResponse(refs));
        assertThat(json).contains("OPENWEATHER_API_KEY");
        assertThat(json).doesNotContain(PLAINTEXT);
        assertThat(json).doesNotContain("secret_value");
        assertThat(json).doesNotContain("secretValue");
    }

    @Test
    void upsertEncryptsValuesAtRest() {
        UUID connectorId = UUID.randomUUID();
        when(repository.connectorExists(connectorId)).thenReturn(true);

        service.upsert(connectorId, Map.of("OPENWEATHER_API_KEY", PLAINTEXT));

        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(repository).upsert(eq(connectorId), eq("OPENWEATHER_API_KEY"), stored.capture());
        assertThat(stored.getValue()).isNotEqualTo(PLAINTEXT);
        assertThat(stored.getValue()).doesNotContain(PLAINTEXT);
        assertThat(cipher.decrypt(stored.getValue())).isEqualTo(PLAINTEXT);
    }

    @Test
    void valuesForDecryptsStoredSecretsForInjection() {
        UUID connectorId = UUID.randomUUID();
        when(repository.findEncryptedValues(connectorId))
                .thenReturn(Map.of("OPENWEATHER_API_KEY", cipher.encrypt(PLAINTEXT)));

        assertThat(service.valuesFor(connectorId)).containsEntry("OPENWEATHER_API_KEY", PLAINTEXT);
    }

    @Test
    void listRefsRejectsUnknownConnector() {
        UUID connectorId = UUID.randomUUID();
        when(repository.connectorExists(connectorId)).thenReturn(false);

        assertThatThrownBy(() -> service.listRefs(connectorId))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        verify(repository, never()).findRefs(any());
    }

    @Test
    void upsertRejectsInvalidSecretRef() {
        UUID connectorId = UUID.randomUUID();
        when(repository.connectorExists(connectorId)).thenReturn(true);

        assertThatThrownBy(() -> service.upsert(connectorId, Map.of("bad-ref", "value")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(repository, never()).upsert(any(), any(), any());
    }
}
