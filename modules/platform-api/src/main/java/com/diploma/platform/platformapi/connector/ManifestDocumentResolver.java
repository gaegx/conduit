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
     * Research-only creates use a placeholder draft until research.finished SUCCESS.
     */
    JsonNode resolve(CreateConnectorRequest request) {
        boolean hasResearch = request.researchInput() != null
                && !request.researchInput().isNull()
                && request.researchInput().isObject();
        boolean hasYaml = request.manifestYaml() != null && !request.manifestYaml().isBlank();
        boolean hasObject = request.manifest() != null && !request.manifest().isNull();

        if (hasResearch && (hasYaml || hasObject)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Provide either researchInput or a manifest, not both");
        }
        if (hasYaml && hasObject) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Provide either manifestYaml or manifest, not both");
        }
        if (!hasYaml && !hasObject && !hasResearch) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Manifest or researchInput is required");
        }

        if (hasResearch) {
            return loadClasspathYaml("manifests/research-draft.yaml");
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

    JsonNode loadClasspathYaml(String classpathLocation) {
        try (var in = Thread.currentThread().getContextClassLoader().getResourceAsStream(classpathLocation)) {
            if (in == null) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Missing classpath resource " + classpathLocation);
            }
            JsonNode tree = yamlMapper.readTree(in);
            if (tree == null || !tree.isObject()) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Invalid draft manifest resource");
            }
            return tree;
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to load draft manifest: " + ex.getMessage());
        }
    }

    ObjectMapper jsonMapper() {
        return jsonMapper;
    }
}
