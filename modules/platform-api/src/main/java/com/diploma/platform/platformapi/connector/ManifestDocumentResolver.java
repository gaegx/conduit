package com.diploma.platform.platformapi.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class ManifestDocumentResolver {

    private final ObjectMapper jsonMapper;
    private final ObjectMapper yamlMapper;

    ManifestDocumentResolver(ObjectMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.yamlMapper = new ObjectMapper(new YAMLFactory()).findAndRegisterModules();
    }

    /**
     * Resolves request payload to a JSON object tree stored in Postgres.
     */
    JsonNode resolve(CreateConnectorRequest request) {
        boolean hasYaml = request.manifestYaml() != null && !request.manifestYaml().isBlank();
        boolean hasObject = request.manifest() != null && !request.manifest().isNull();

        if (hasYaml && hasObject) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Provide either manifestYaml or manifest, not both");
        }
        if (!hasYaml && !hasObject) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Manifest is required (manifestYaml or manifest)");
        }

        if (hasYaml) {
            try {
                JsonNode tree = yamlMapper.readTree(request.manifestYaml());
                if (tree == null || !tree.isObject()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifestYaml must be a YAML object");
                }
                return tree;
            } catch (ResponseStatusException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid manifest YAML: " + ex.getMessage());
            }
        }

        if (!request.manifest().isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifest must be a JSON object");
        }
        return request.manifest();
    }

    ObjectMapper jsonMapper() {
        return jsonMapper;
    }
}
