package com.diploma.platform.platformapi.pipeline;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.diploma.platform.platformapi.artifact.ContentDigests;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

/**
 * Emits a JAVA_SDK package whose digest is the publication identity.
 * Execution still loads the trusted manifest; the generated project wraps that manifest.
 */
@Component
public class JavaSdkPackageFactory {

    private final ObjectMapper objectMapper;

    public JavaSdkPackageFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public GeneratedPackage generate(String connectorId, String manifestYaml, JsonNode apiModel) {
        String slug = connectorId == null || connectorId.isBlank() ? "connector" : connectorId;
        String className = className(slug);
        List<PackageFile> files = new ArrayList<>();
        files.add(new PackageFile("manifest.yaml", manifestYaml.endsWith("\n") ? manifestYaml : manifestYaml + "\n"));
        files.add(new PackageFile("api-model.json", pretty(apiModel)));
        files.add(new PackageFile("pom.xml", pom(slug)));
        files.add(new PackageFile(
                "src/main/java/com/diploma/generated/" + className + ".java",
                source(className)));
        files.add(new PackageFile("README.md", readme(slug)));
        files.sort(Comparator.comparing(PackageFile::path));

        String digest = ContentDigests.sha256(canonicalBytes(files));
        ObjectNode root = objectMapper.createObjectNode();
        root.put("packageKind", "JAVA_SDK");
        root.put("connectorId", slug);
        root.put("digest", digest);
        ArrayNode array = root.putArray("files");
        for (PackageFile file : files) {
            ObjectNode node = array.addObject();
            node.put("path", file.path());
            node.put("content", file.content());
        }
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
            return new GeneratedPackage(digest, bytes, files);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize JAVA_SDK package", e);
        }
    }

    private byte[] canonicalBytes(List<PackageFile> files) {
        StringBuilder canonical = new StringBuilder();
        for (PackageFile file : files) {
            canonical.append(file.path()).append('\n').append(file.content()).append('\n');
        }
        return canonical.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String pretty(JsonNode apiModel) {
        try {
            JsonNode node = apiModel == null || apiModel.isNull() ? objectMapper.createObjectNode() : apiModel;
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n";
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize api-model", e);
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

                Generated JAVA_SDK package. Platform execution uses the trusted manifest digest.
                GitHub is export only.
                """.formatted(connectorId);
    }

    public record PackageFile(String path, String content) {
    }

    public record GeneratedPackage(String digest, byte[] bytes, List<PackageFile> files) {
    }
}
