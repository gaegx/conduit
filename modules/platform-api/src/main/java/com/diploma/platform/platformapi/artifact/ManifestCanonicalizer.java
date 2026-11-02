package com.diploma.platform.platformapi.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ManifestCanonicalizer {

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    /**
     * Prefer original YAML text when provided; otherwise serialize JSON tree to YAML.
     * Normalizes newlines to {@code \n}.
     */
    public String canonicalYaml(String manifestYaml, JsonNode manifestTree) {
        if (manifestYaml != null && !manifestYaml.isBlank()) {
            return normalizeNewlines(manifestYaml.stripTrailing() + "\n");
        }
        try {
            return normalizeNewlines(yamlMapper.writeValueAsString(manifestTree));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to canonicalize manifest");
        }
    }

    public JsonNode parseYaml(String yaml) {
        try {
            JsonNode tree = yamlMapper.readTree(yaml);
            if (tree == null || !tree.isObject()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Manifest must be a YAML object");
            }
            return tree;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid manifest YAML: " + e.getMessage());
        }
    }

    private static String normalizeNewlines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }
}
