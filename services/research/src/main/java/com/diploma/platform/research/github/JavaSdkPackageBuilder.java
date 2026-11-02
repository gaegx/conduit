package com.diploma.platform.research.github;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reserved builder for future Java/SDK connector projects.
 * Selected via {@link ConnectorPackageKind#JAVA_SDK}; not implemented yet.
 */
@Component
public class JavaSdkPackageBuilder implements ConnectorPackageBuilder {

    @Override
    public ConnectorPackageKind kind() {
        return ConnectorPackageKind.JAVA_SDK;
    }

    @Override
    public List<RepoFile> build(String connectorId, JsonNode apiModel, String manifestYaml) {
        throw new ResponseStatusException(
                HttpStatus.NOT_IMPLEMENTED,
                "JAVA_SDK package kind is reserved; use MANIFEST for now "
                        + "(codegen will emit pom.xml + SPI sources under connectors/<id>/)");
    }
}
