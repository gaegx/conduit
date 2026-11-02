package com.diploma.platform.research.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.research.ResearchOrchestrator;
import com.diploma.platform.research.ResearchStatus;
import com.diploma.platform.research.gap.GapDetector;
import com.diploma.platform.research.gap.QuestionBuilder;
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
import com.diploma.platform.research.AnswerApplier;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class ResearchCommandConsumerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CapturingFactPublisher facts = new CapturingFactPublisher();
    private final ResearchCommandConsumer consumer = new ResearchCommandConsumer(
            orchestrator(),
            facts,
            objectMapper);

    @Test
    void researchStartPublishesFinishedSuccess() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ObjectNode input = objectMapper.createObjectNode();
        input.put("openapiInline", openapi);
        input.put("userIntent", "Poll current weather for Moscow every 60 seconds");
        ObjectNode params = input.putObject("paramsHints");
        params.put("city", "Moscow");
        ObjectNode creds = input.putObject("credentialsHints");
        creds.put("secretRef", "OPENWEATHER_API_KEY");

        ObjectNode payload = objectMapper.createObjectNode();
        payload.set("input", input);
        payload.put("round", 0);

        EventEnvelope command = new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.RESEARCH_START,
                "conn-1",
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                PipelineStageName.RESEARCH,
                Instant.now(),
                payload);

        consumer.onMessage(command);

        assertThat(facts.published).hasSize(1);
        assertThat(facts.published.getFirst().type()).isEqualTo(EventType.RESEARCH_FINISHED);
        assertThat(facts.published.getFirst().payload().path("status").asText())
                .isEqualTo(ResearchStatus.SUCCESS.name());
        assertThat(facts.published.getFirst().payload().path("manifestYaml").asText()).isNotBlank();
    }

    @Test
    void ignoresNonResearchCommands() {
        EventEnvelope command = new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_START,
                "conn-1",
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                PipelineStageName.SANDBOX,
                Instant.now(),
                objectMapper.createObjectNode());

        consumer.onMessage(command);
        assertThat(facts.published).isEmpty();
    }

    private ResearchOrchestrator orchestrator() {
        InMemoryGithubClient github = new InMemoryGithubClient();
        return new ResearchOrchestrator(
                new OpenApiToApiModelParser(objectMapper),
                new DocsExtractor(new DisabledLlmClient(), objectMapper),
                new OperationSelector(),
                new ManifestComposer(),
                new ManifestCritic(),
                github,
                new ConnectorPublisher(
                        github,
                        List.of(new ManifestPackageBuilder(objectMapper), new JavaSdkPackageBuilder())),
                new GapDetector(),
                new QuestionBuilder(),
                new AnswerApplier());
    }

    private static final class CapturingFactPublisher implements FactPublisher {
        private final List<EventEnvelope> published = new ArrayList<>();

        @Override
        public void publish(EventEnvelope envelope) {
            published.add(envelope);
        }
    }
}
