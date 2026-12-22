package com.diploma.platform.research.pipeline;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.api.StudyResponse;
import com.diploma.platform.research.github.ConnectorPublisher;
import com.diploma.platform.research.github.InMemoryGithubClient;
import com.diploma.platform.research.github.JavaSdkPackageBuilder;
import com.diploma.platform.research.github.ManifestPackageBuilder;
import com.diploma.platform.research.llm.DisabledLlmClient;
import com.diploma.platform.research.llm.DocsExtractor;
import com.diploma.platform.research.openapi.OpenApiToApiModelParser;
import com.diploma.platform.research.fetch.SsrfGuardedUrlFetcher;
import com.diploma.platform.research.AnswerApplier;
import com.diploma.platform.research.ResearchOrchestrator;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StudyPipelineTest {

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final StudyService studyService = new StudyService(orchestrator());

    private ResearchOrchestrator orchestrator() {
        InMemoryGithubClient github = new InMemoryGithubClient();
        return new ResearchOrchestrator(
                new OpenApiToApiModelParser(jsonMapper),
                new DocsExtractor(new DisabledLlmClient(), jsonMapper),
                new OperationSelector(),
                new ManifestComposer(),
                new ManifestCritic(),
                github,
                new ConnectorPublisher(
                        github,
                        List.of(new ManifestPackageBuilder(jsonMapper), new JavaSdkPackageBuilder(jsonMapper))),
                new GapDetector(),
                new QuestionBuilder(),
                new AnswerApplier(),
                new SsrfGuardedUrlFetcher(),
                new ParameterResolver(new SsrfGuardedUrlFetcher(), new DisabledLlmClient(), jsonMapper),
                new com.diploma.platform.research.llm.IntentTranslator(new DisabledLlmClient()));
    }

    @Test
    void openApiPathProducesValidManifest() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        StudyResponse response = studyService.study(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Poll current weather for Moscow every 60 seconds in metric units",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertEquals(java.util.List.of("getCurrentWeather"), response.selectedOperationIds());
        assertNull(response.publish());
        assertTrue(response.confidence() >= 0.5);
        assertEquals("https://api.openweathermap.org", response.apiModel().path("api").path("baseUrl").asText());

        var yaml = new ObjectMapper(new YAMLFactory()).readTree(response.manifestYaml());
        assertEquals("connector.diploma/v1", yaml.path("apiVersion").asText());
        assertEquals("openweather-current", yaml.path("metadata").path("id").asText());
        assertEquals("GET", yaml.path("spec").path("source").path("method").asText());
        assertEquals(
                "https://api.openweathermap.org/data/2.5/weather",
                yaml.path("spec").path("source").path("url").asText());
        assertEquals("{{params.city}}", yaml.path("spec").path("source").path("query").path("q").asText());
        assertEquals(
                "{{secrets.OPENWEATHER_API_KEY}}",
                yaml.path("spec").path("source").path("query").path("appid").asText());
        assertEquals("60s", yaml.path("spec").path("polling").path("interval").asText());
        assertEquals("metric", yaml.path("spec").path("source").path("query").path("units").asText());
        assertTrue(yaml.path("spec").path("map").path("fields").has("temp"));
    }
}
