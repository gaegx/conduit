package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.ConnectorVersionRef;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class ConnectorVersionResearchTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void rerunsResearchWhenSuccessfulManifestStillMissesRequiredParams() {
        ObjectNode input = mapper.createObjectNode();
        input.put("userIntent", "Current weather forecast every 30 seconds");
        ObjectNode manifest = mapper.createObjectNode();
        manifest.putObject("spec").putObject("source").putObject("query")
                .put("latitude", "{{params.latitude}}")
                .put("longitude", "{{params.longitude}}");

        assertThat(version(input, "SUCCESS", manifest).needsResearch()).isTrue();
    }

    @Test
    void rerunsResearchWhenCurrentQueryIsMappedToUnrequestedHourlyFields() {
        ObjectNode input = mapper.createObjectNode();
        input.put("userIntent", "Current weather forecast every 30 seconds");
        input.putObject("paramsHints")
                .put("latitude", "55.75204")
                .put("longitude", "37.61781")
                .put("current", "temperature_2m");
        ObjectNode manifest = mapper.createObjectNode();
        ObjectNode spec = manifest.putObject("spec");
        spec.putObject("source").putObject("query")
                .put("latitude", "55.75204")
                .put("longitude", "37.61781")
                .put("current", "temperature_2m");
        spec.putObject("map").putObject("fields")
                .put("temperature_2m", "$.hourly.temperature_2m")
                .put("rain", "$.hourly.rain");

        assertThat(version(input, "SUCCESS", manifest).needsResearch()).isTrue();
    }

    @Test
    void skipsResearchForManualManifestEditEvenWhenPlaceholderHasNoHint() {
        ObjectNode input = mapper.createObjectNode();
        input.put("manualEdit", true);
        input.putObject("paramsHints");
        ObjectNode manifest = mapper.createObjectNode();
        manifest.putObject("spec").putObject("source").putObject("query")
                .put("latitude", "{{params.latitude}}");

        assertThat(version(input, "SUCCESS", manifest).needsResearch()).isFalse();
    }

    @Test
    void skipsResearchWhenPlaceholderValuesAreAlreadyStored() {
        ObjectNode input = mapper.createObjectNode();
        input.putObject("paramsHints").put("city", "Moscow");
        ObjectNode manifest = mapper.createObjectNode();
        manifest.putObject("spec").putObject("source").putObject("query").put("q", "{{params.city}}");

        assertThat(version(input, "SUCCESS", manifest).needsResearch()).isFalse();
    }

    private ConnectorVersionRef version(ObjectNode input, String status, ObjectNode manifest) {
        return new ConnectorVersionRef(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                manifest,
                "sha256:abc",
                "s3://connectors/x",
                input,
                status,
                null,
                null,
                null);
    }
}
