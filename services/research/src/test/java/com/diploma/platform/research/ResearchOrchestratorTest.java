package com.diploma.platform.research;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.github.ConnectorPublisher;
import com.diploma.platform.research.github.InMemoryGithubClient;
import com.diploma.platform.research.github.JavaSdkPackageBuilder;
import com.diploma.platform.research.github.ManifestPackageBuilder;
import com.diploma.platform.research.llm.DisabledLlmClient;
import com.diploma.platform.research.llm.DocsExtractor;
import com.diploma.platform.research.openapi.OpenApiToApiModelParser;
import com.diploma.platform.research.pipeline.ManifestComposer;
import com.diploma.platform.research.pipeline.ManifestCritic;
import com.diploma.platform.research.pipeline.OperationSelector;
import com.diploma.platform.research.fetch.SsrfGuardedUrlFetcher;
import com.diploma.platform.research.fetch.UrlFetcher;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResearchOrchestratorTest {

    private final ObjectMapper jsonMapper = new ObjectMapper();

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
                new com.diploma.platform.research.pipeline.ParameterResolver(
                        new SsrfGuardedUrlFetcher(), new DisabledLlmClient(), jsonMapper),
                new com.diploma.platform.research.llm.IntentTranslator(new DisabledLlmClient()));
    }

    private ResearchOrchestrator orchestrator(UrlFetcher fetcher) {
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
                fetcher,
                new com.diploma.platform.research.pipeline.ParameterResolver(
                        fetcher, new DisabledLlmClient(), jsonMapper),
                new com.diploma.platform.research.llm.IntentTranslator(new DisabledLlmClient()));
    }

    @Test
    void openApiWithIntervalSucceeds() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator().run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Poll current weather for Moscow every 60 seconds",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertEquals(ResearchStatus.SUCCESS, result.status());
        assertNotNull(result.manifestYaml());
        assertTrue(result.questions().isEmpty());
    }

    @Test
    void openApiWithoutIntervalNeedsInput() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator().run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Poll current weather for Moscow",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertEquals(ResearchStatus.NEEDS_INPUT, result.status());
        assertFalse(result.questions().isEmpty());
        assertTrue(result.questions().stream().anyMatch(q -> q.gap() == GapCode.POLLING_INTERVAL));
    }

    @Test
    void resumeWithPollingIntervalHintSucceeds() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator().run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Poll current weather for Moscow",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY"),
                null,
                "60s",
                null,
                null));

        assertEquals(ResearchStatus.SUCCESS, result.status());
        assertNotNull(result.manifestYaml());
    }

    @Test
    void sourceUrlIsCountedAsExclusiveSource() {
        ResearchResult result = orchestrator().run(new StudyRequest(
                "https://example.com/docs",
                null,
                null,
                "some docs",
                null,
                null,
                "Poll current weather for Moscow every 60 seconds",
                Map.of(),
                Map.of()));

        assertEquals(ResearchStatus.FAILED, result.status());
        assertEquals("INPUT_INVALID", result.errorCode());
    }

    @Test
    void openapiUrlToLoopbackIsRejected() {
        ResearchResult result = orchestrator().run(new StudyRequest(
                null,
                "http://127.0.0.1/openapi.yaml",
                null,
                null,
                null,
                null,
                "Poll current weather for Moscow every 60 seconds",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertEquals(ResearchStatus.FAILED, result.status());
        assertEquals("SSRF_BLOCKED", result.errorCode());
    }

    @Test
    void sourceUrlOpenApiIsParsedWithoutLlm() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator(url -> openapi).run(new StudyRequest(
                "https://example.com/openapi.yaml",
                null,
                null,
                null,
                null,
                null,
                "Poll current weather for Moscow every 60 seconds",
                Map.of("city", "Moscow"),
                Map.of("secretRef", "OPENWEATHER_API_KEY")));

        assertEquals(ResearchStatus.SUCCESS, result.status());
        assertNotNull(result.manifestYaml());
    }

    @Test
    void resolvesRequiredCoordinatesFromConnectorName() throws Exception {
        String openapi = new ClassPathResource("fixtures/open-meteo-forecast.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator(url -> {
            if (url.contains("geocoding-api.open-meteo.com")) {
                return "{\"results\":[{\"latitude\":55.75,\"longitude\":37.62}]}";
            }
            throw new IllegalStateException(url);
        }).run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Current weather forecast every 30 seconds",
                Map.of(),
                Map.of(),
                "http",
                "30s",
                null,
                null,
                "Open-Meteo Moscow"));

        assertEquals(ResearchStatus.SUCCESS, result.status());
        assertTrue(result.manifestYaml().contains("55.75"));
        assertTrue(result.manifestYaml().contains("37.62"));
        assertEquals("55.75", result.paramsHints().get("latitude"));
        assertTrue(result.questions().isEmpty());
    }

    @Test
    void asksForRequiredCoordinatesWhenContextHasNoPlace() throws Exception {
        String openapi = new ClassPathResource("fixtures/open-meteo-forecast.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ResearchResult result = orchestrator().run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "Current weather forecast every 30 seconds",
                Map.of(),
                Map.of(),
                "http",
                "30s",
                null,
                null,
                "Open-Meteo"));

        assertEquals(ResearchStatus.NEEDS_INPUT, result.status());
        assertTrue(result.questions().stream().anyMatch(q ->
                q.gap() == GapCode.REQUIRED_PARAM && q.prompt().contains("latitude")));
        assertTrue(result.questions().stream().anyMatch(q ->
                q.gap() == GapCode.REQUIRED_PARAM && q.prompt().contains("longitude")));
    }

    @Test
    void translatesRussianIntentBeforeSelectingOperation() {
        com.diploma.platform.research.llm.LlmClient llm = new com.diploma.platform.research.llm.LlmClient() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public String complete(
                    com.diploma.platform.research.llm.LlmRole role,
                    String systemPrompt,
                    String userMessage) {
                return "latest euro dollar exchange rate every 30 seconds";
            }
        };
        InMemoryGithubClient github = new InMemoryGithubClient();
        ResearchOrchestrator translating = new ResearchOrchestrator(
                new OpenApiToApiModelParser(jsonMapper),
                new DocsExtractor(llm, jsonMapper),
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
                new com.diploma.platform.research.pipeline.ParameterResolver(
                        new SsrfGuardedUrlFetcher(), llm, jsonMapper),
                new com.diploma.platform.research.llm.IntentTranslator(llm));

        String openapi = """
                openapi: 3.0.3
                info:
                  title: Frankfurter API
                  version: "1"
                servers:
                  - url: https://api.frankfurter.dev/v2
                paths:
                  /coverage:
                    get:
                      operationId: getCoverage
                      summary: Get queryable history coverage
                      responses:
                        "200":
                          description: Coverage
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  start_date:
                                    type: string
                  /rates:
                    get:
                      operationId: getRates
                      summary: Get exchange rates
                      description: Returns the latest exchange rates.
                      responses:
                        "200":
                          description: Rates
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  rate:
                                    type: number
                """;

        ResearchResult result = translating.run(new StudyRequest(
                null,
                null,
                openapi,
                null,
                null,
                null,
                "последний курс евро и доллара каждые 30 секунд",
                Map.of(),
                Map.of(),
                "http",
                "30s",
                null,
                null,
                "Frankfurter EUR USD"));

        assertEquals(ResearchStatus.SUCCESS, result.status());
        assertEquals(List.of("getRates"), result.selectedOperationIds());
        assertTrue(result.manifestYaml().contains("/rates"));
    }

    @Test
    void sourceUrlDocsGoesToDocsExtractor() {
        ResearchResult result = orchestrator(url -> "# Weather API\nGET /weather").run(new StudyRequest(
                "https://example.com/docs.md",
                null,
                null,
                null,
                null,
                null,
                "Poll current weather for Moscow every 60 seconds",
                Map.of(),
                Map.of()));

        assertEquals(ResearchStatus.FAILED, result.status());
        assertEquals("LLM_UNAVAILABLE", result.errorCode());
    }
}
