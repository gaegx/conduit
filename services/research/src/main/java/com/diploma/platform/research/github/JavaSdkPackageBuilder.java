package com.diploma.platform.research.github;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

/**
 * Emits a Java/SDK connector project after RESEARCH SUCCESS.
 * The package digest covers the generated files and is written to {@code package.sha256}.
 */
@Component
public class JavaSdkPackageBuilder implements ConnectorPackageBuilder {

    private final ObjectMapper objectMapper;

    public JavaSdkPackageBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public ConnectorPackageKind kind() {
        return ConnectorPackageKind.JAVA_SDK;
    }

    @Override
    public List<RepoFile> build(String connectorId, JsonNode apiModel, String manifestYaml) {
        String slug = connectorId == null || connectorId.isBlank() ? "connector" : connectorId;
        String className = className(slug);
        List<RepoFile> files = new ArrayList<>();
        files.add(new RepoFile(slug + "/manifest.yaml", manifestYaml, "manifest"));
        files.add(new RepoFile(slug + "/api-model.json", pretty(apiModel), "api-model"));
        files.add(new RepoFile(slug + "/pom.xml", pom(slug), "pom"));
        files.add(new RepoFile(
                slug + "/src/main/java/com/diploma/generated/" + className + ".java",
                source(className),
                "sdk-main"));
        files.add(new RepoFile(slug + "/README.md", readme(slug), "readme"));
        files.sort(Comparator.comparing(RepoFile::path));
        String digest = digest(files);
        files.add(new RepoFile(slug + "/package.sha256", digest + "\n", "digest"));
        return files;
    }

    static String digest(List<RepoFile> files) {
        try {
            StringBuilder canonical = new StringBuilder();
            files.stream()
                    .sorted(Comparator.comparing(RepoFile::path))
                    .forEach(file -> canonical.append(file.path()).append('\n').append(file.content()).append('\n'));
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is required for JAVA_SDK package digest", e);
        }
    }

    private String pretty(JsonNode apiModel) {
        try {
            JsonNode node = apiModel == null || apiModel.isNull() ? objectMapper.createObjectNode() : apiModel;
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n";
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize api-model.json", e);
        }
    }

    private static String className(String connectorId) {
        StringBuilder name = new StringBuilder();
        boolean upper = true;
        for (char c : connectorId.toCharArray()) {
            if (c == '-' || c == '_') {
                upper = true;
                continue;
            }
            name.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) {
            name.insert(0, "Connector");
        }
        return name.append("Connector").toString();
    }

    private static String pom(String connectorId) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.diploma.generated</groupId>
                  <artifactId>%s</artifactId>
                  <version>1.0.0</version>
                  <properties>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                  <dependencies>
                    <dependency>
                      <groupId>com.diploma.platform</groupId>
                      <artifactId>connector-sdk</artifactId>
                      <version>0.0.1-SNAPSHOT</version>
                    </dependency>
                  </dependencies>
                </project>
                """.formatted(connectorId);
    }

    private static String source(String className) {
        return """
                package com.diploma.generated;

                /**
                 * Generated JAVA_SDK entry. Runtime loads manifest.yaml and delegates to the platform runner.
                 */
                public final class %s {
                    private %s() {
                    }

                    public static void main(String[] args) {
                        System.out.println("JAVA_SDK package %s delegates execution to diploma/connector-runner");
                    }
                }
                """.formatted(className, className, className);
    }

    private static String readme(String connectorId) {
        return """
                # %s

                Generated JAVA_SDK package after research SUCCESS.
                Platform execution uses the trusted manifest digest. GitHub is export only.
                """.formatted(connectorId);
    }
}
