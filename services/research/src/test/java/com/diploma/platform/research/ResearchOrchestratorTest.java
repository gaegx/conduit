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
                        List.of(new ManifestPackageBuilder(jsonMapper), new JavaSdkPackageBuilder())),
                new GapDetector(),
                new QuestionBuilder(),
                new AnswerApplier());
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
}
