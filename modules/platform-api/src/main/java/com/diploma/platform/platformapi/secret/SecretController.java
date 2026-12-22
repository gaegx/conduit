package com.diploma.platform.platformapi.secret;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import com.diploma.platform.platformapi.connector.ConnectorAccess;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connectors")
class SecretController {

    private final SecretService secretService;
    private final ConnectorAccess access;

    SecretController(SecretService secretService, ConnectorAccess access) {
        this.secretService = secretService;
        this.access = access;
    }

    @GetMapping("/{id}/secrets")
    SecretRefsResponse list(@PathVariable UUID id) {
        access.requireOwned(id);
        return new SecretRefsResponse(secretService.listRefs(id));
    }

    @PutMapping("/{id}/secrets")
    SecretRefsResponse upsert(@PathVariable UUID id, @RequestBody UpsertSecretsRequest request) {
        access.requireOwned(id);
        Map<String, String> secrets = request == null ? null : request.secrets();
        return new SecretRefsResponse(secretService.upsert(id, secrets));
    }
}

record SecretRefsResponse(List<String> refs) {
}

record UpsertSecretsRequest(Map<String, String> secrets) {
}
