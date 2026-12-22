package com.diploma.platform.research.github;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.api.StudyResponse;
import com.diploma.platform.research.llm.DisabledLlmClient;
import com.diploma.platform.research.llm.DocsExtractor;
import com.diploma.platform.research.openapi.OpenApiToApiModelParser;
import com.diploma.platform.research.pipeline.ManifestComposer;
import com.diploma.platform.research.pipeline.ManifestCritic;
import com.diploma.platform.research.pipeline.OperationSelector;
import com.diploma.platform.research.pipeline.StudyService;
import com.diploma.platform.research.fetch.SsrfGuardedUrlFetcher;
import com.diploma.platform.research.AnswerApplier;
import com.diploma.platform.research.ResearchOrchestrator;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubStudyIntegrationTest {

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final InMemoryGithubClient github = new InMemoryGithubClient();
    private final ConnectorPublisher publisher = new ConnectorPublisher(
            github,
            List.of(new ManifestPackageBuilder(jsonMapper), new JavaSdkPackageBuilder(jsonMapper)));
    private final StudyService studyService = new StudyService(new ResearchOrchestrator(
            new OpenApiToApiModelParser(jsonMapper),
            new DocsExtractor(new DisabledLlmClient(), jsonMapper),
            new OperationSelector(),
            new ManifestComposer(),
            new ManifestCritic(),
            github,
            publisher,
            new GapDetector(),
            new QuestionBuilder(),
            new AnswerApplier(),
            new SsrfGuardedUrlFetcher(),
            new com.diploma.platform.research.pipeline.ParameterResolver(
                    new SsrfGuardedUrlFetcher(), new DisabledLlmClient(), jsonMapper),
            new com.diploma.platform.research.llm.IntentTranslator(new DisabledLlmClient())));

    @Test
    void readsOpenApiFromGithubAndPublishesManifestPackage() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        github.put("acme", "api-docs", "openapi/weather.yaml", "main", openapi);

        StudyResponse response = studyService.study(new StudyRequest(
                null,
                null,
                null,
                null,
                new GithubSource("acme", "api-docs", "openapi/weather.yaml", "main", GithubSourceKind.OPENAPI),
                new GithubPublish("acme", "connectors", "main", "connectors", ConnectorPackageKind.MANIFEST),
                "Poll current weather for Moscow every 60 seconds in metric units",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertNotNull(response.publish());
        assertEquals(ConnectorPackageKind.MANIFEST, response.publish().packageKind());
        assertTrue(response.publish().paths().contains("connectors/openweather-current/manifest.yaml"));
        assertNotNull(github.get("acme", "connectors", "connectors/openweather-current/manifest.yaml", "main"));
        assertNotNull(github.get("acme", "connectors", "connectors/openweather-current/api-model.json", "main"));
        assertNotNull(github.get("acme", "connectors", "connectors/openweather-current/README.md", "main"));
        assertTrue(github.get("acme", "connectors", "connectors/openweather-current/manifest.yaml", "main")
                .contains("apiVersion: connector.diploma/v1"));
    }

    @Test
    void javaSdkPackageKindPublishesSourcesAndDigest() {
        var result = publisher.publish(
                new GithubPublish("acme", "connectors", "main", "connectors", ConnectorPackageKind.JAVA_SDK),
                "demo",
                jsonMapper.createObjectNode(),
                "apiVersion: connector.diploma/v1\n");
        assertEquals(ConnectorPackageKind.JAVA_SDK, result.packageKind());
        assertTrue(result.paths().contains("connectors/demo/pom.xml"));
        assertTrue(result.paths().contains("connectors/demo/package.sha256"));
        assertNotNull(github.get("acme", "connectors", "connectors/demo/src/main/java/com/diploma/generated/DemoConnector.java", "main"));
        assertTrue(github.get("acme", "connectors", "connectors/demo/package.sha256", "main").startsWith("sha256:"));
    }
}
