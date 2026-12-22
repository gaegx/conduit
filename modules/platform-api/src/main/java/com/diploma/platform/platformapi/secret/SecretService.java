package com.diploma.platform.platformapi.secret;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SecretService {

    private static final Pattern SECRET_REF = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final int MAX_REF_LENGTH = 128;
    private static final int MAX_VALUE_LENGTH = 8192;

    private final SecretRepository repository;
    private final SecretCipher cipher;

    SecretService(SecretRepository repository, SecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<String> listRefs(UUID connectorId) {
        requireConnector(connectorId);
        return repository.findRefs(connectorId);
    }

    @Transactional
    public List<String> upsert(UUID connectorId, Map<String, String> secrets) {
        requireConnector(connectorId);
        if (secrets == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "secrets map is required");
        }
        for (Map.Entry<String, String> entry : secrets.entrySet()) {
            String ref = entry.getKey();
            String value = entry.getValue();
            validate(ref, value);
            repository.upsert(connectorId, ref, cipher.encrypt(value));
        }
        return repository.findRefs(connectorId);
    }

    @Transactional(readOnly = true)
    public Map<String, String> valuesFor(UUID connectorId) {
        Map<String, String> decrypted = new LinkedHashMap<>();
        repository.findEncryptedValues(connectorId)
                .forEach((ref, encrypted) -> decrypted.put(ref, cipher.decrypt(encrypted)));
        return decrypted;
    }

    private void requireConnector(UUID connectorId) {
        if (!repository.connectorExists(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found");
        }
    }

    private static void validate(String ref, String value) {
        if (ref == null || ref.isBlank() || ref.length() > MAX_REF_LENGTH || !SECRET_REF.matcher(ref).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid secret ref");
        }
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret value is required");
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret value is too long");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret value contains illegal characters");
        }
    }
}
