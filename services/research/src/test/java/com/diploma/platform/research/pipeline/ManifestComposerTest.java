package com.diploma.platform.research.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.junit.jupiter.api.Test;

class ManifestComposerTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    @Test
    void postBodyParameterIsWrittenToManifestBody() throws Exception {
        ObjectNode apiModel = json.createObjectNode();
        ObjectNode api = apiModel.putObject("api");
        api.put("title", "Postman Echo API");
        api.put("baseUrl", "https://postman-echo.com");
        apiModel.putArray("authSchemes");

        ObjectNode operation = json.createObjectNode();
        operation.put("id", "echoPost");
        operation.put("method", "POST");
        operation.put("path", "/post");
        ObjectNode parameter = operation.putArray("parameters").addObject();
        parameter.put("name", "message");
        parameter.put("in", "body");
        parameter.put("required", true);
        ObjectNode schema = operation.putObject("responseSchema");
        schema.put("type", "object");
        schema.putObject("properties").putObject("json").put("type", "object");

        String manifest = new ManifestComposer().compose(
                apiModel,
                operation,
                "Poll the echo endpoint every 5 seconds",
                Map.of(),
                Map.of());

        var root = yaml.readTree(manifest);
        assertThat(root.path("spec").path("source").path("method").asText()).isEqualTo("POST");
        assertThat(root.path("spec").path("source").path("body").path("message").asText())
                .isEqualTo("{{params.message}}");
        assertThat(root.path("spec").path("source").path("headers").path("content-type").asText())
                .isEqualTo("application/json");
    }

    @Test
    void requestBodySchemaFieldsAreWrittenToManifestBody() throws Exception {
        ObjectNode apiModel = json.createObjectNode();
        ObjectNode api = apiModel.putObject("api");
        api.put("title", "Postman Echo API");
        api.put("baseUrl", "https://postman-echo.com");
        apiModel.putArray("authSchemes");

        ObjectNode operation = json.createObjectNode();
        operation.put("id", "postEcho");
        operation.put("method", "POST");
        operation.put("path", "/post");
        operation.putArray("parameters");
        ObjectNode requestBody = operation.putObject("requestBody");
        requestBody.put("required", true);
        ObjectNode schema = requestBody.putObject("schema");
        schema.put("type", "object");
        schema.putArray("required").add("message");
        schema.putObject("properties").putObject("message").put("type", "string");

        String manifest = new ManifestComposer().compose(
                apiModel,
                operation,
                "Poll the echo endpoint every 5 seconds",
                Map.of(),
                Map.of());

        var root = yaml.readTree(manifest);
        assertThat(root.path("spec").path("source").path("body").path("message").asText())
                .isEqualTo("{{params.message}}");
    }

    @Test
    void objectArrayIsMappedAsEveryItem() throws Exception {
        ObjectNode apiModel = json.createObjectNode();
        ObjectNode api = apiModel.putObject("api");
        api.put("title", "USGS Earthquake GeoJSON Summary Feeds");
        api.put("baseUrl", "https://earthquake.usgs.gov");
        apiModel.putArray("authSchemes");

        ObjectNode operation = json.createObjectNode();
        operation.put("id", "allHour");
        operation.put("method", "GET");
        operation.put("path", "/earthquakes/feed/v1.0/summary/all_hour.geojson");
        operation.putArray("parameters");
        ObjectNode schema = operation.putObject("responseSchema");
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("metadata").put("type", "object").putObject("properties")
                .putObject("count").put("type", "integer");
        ObjectNode features = properties.putObject("features");
        features.put("type", "array");
        ObjectNode item = features.putObject("items");
        item.put("type", "object");
        ObjectNode itemProps = item.putObject("properties");
        itemProps.putObject("id").put("type", "string");
        itemProps.putObject("properties").put("type", "object").putObject("properties")
                .putObject("mag").put("type", "number");

        String manifest = new ManifestComposer().compose(
                apiModel,
                operation,
                "All earthquakes from the last hour every 30 seconds",
                Map.of(),
                Map.of());

        var fields = yaml.readTree(manifest).path("spec").path("map").path("fields");
        assertThat(fields.path("id").asText()).isEqualTo("$.features[*].id");
        assertThat(fields.path("mag").asText()).isEqualTo("$.features[*].properties.mag");
        assertThat(fields.path("count").asText()).isEqualTo("$.metadata.count");
    }

    @Test
    void currentQueryMapsRequestedFieldsFromCurrentInsteadOfHourly() throws Exception {
        ObjectNode apiModel = json.createObjectNode();
        ObjectNode api = apiModel.putObject("api");
        api.put("title", "Open-Meteo Forecast");
        api.put("baseUrl", "https://api.open-meteo.com");
        apiModel.putArray("authSchemes");

        ObjectNode operation = json.createObjectNode();
        operation.put("id", "getForecast");
        operation.put("method", "GET");
        operation.put("path", "/v1/forecast");
        var parameters = operation.putArray("parameters");
        parameters.addObject().put("name", "latitude").put("in", "query").put("required", true);
        parameters.addObject().put("name", "longitude").put("in", "query").put("required", true);
        parameters.addObject().put("name", "current").put("in", "query").put("required", false);
        parameters.addObject().put("name", "hourly").put("in", "query").put("required", false);

        ObjectNode schema = operation.putObject("responseSchema");
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("latitude").put("type", "number");
        properties.putObject("longitude").put("type", "number");
        ObjectNode hourly = properties.putObject("hourly");
        hourly.put("type", "object");
        ObjectNode hourlyProps = hourly.putObject("properties");
        hourlyProps.putObject("time").put("type", "array");
        hourlyProps.putObject("temperature_2m").put("type", "array");
        hourlyProps.putObject("rain").put("type", "array");
        ObjectNode current = properties.putObject("current");
        current.put("type", "object");
        ObjectNode currentProps = current.putObject("properties");
        currentProps.putObject("time").put("type", "string");
        currentProps.putObject("interval").put("type", "number");
        currentProps.putObject("temperature_2m").put("type", "number");
        ObjectNode daily = properties.putObject("daily");
        daily.put("type", "object");
        daily.putObject("properties").putObject("temperature_2m_max").put("type", "array");

        String manifest = new ManifestComposer().compose(
                apiModel,
                operation,
                "Current weather forecast every 30 seconds",
                Map.of(
                        "latitude", "55.75204",
                        "longitude", "37.61781",
                        "current", "temperature_2m"),
                Map.of());

        var fields = yaml.readTree(manifest).path("spec").path("map").path("fields");
        assertThat(fields.path("temperature_2m").asText()).isEqualTo("$.current.temperature_2m");
        assertThat(fields.path("latitude").asText()).isEqualTo("$.latitude");
        assertThat(fields.path("time").asText()).isEqualTo("$.current.time");
        assertThat(fields.has("rain")).isFalse();
        assertThat(fields.has("temperature_2m_max")).isFalse();
        fields.fields().forEachRemaining(entry ->
                assertThat(entry.getValue().asText()).doesNotContain(".hourly.").doesNotContain(".daily."));
    }

    @Test
    void russianDocsIntervalIsReadWhenGoalIsOmitted() {
        assertThat(ManifestComposer.parseInterval("Опрашивать каждые 30 секунд.")).isEqualTo("30s");
        assertThat(ManifestComposer.parseInterval("Обновлять каждые 5 минут.")).isEqualTo("5m");
    }

    @Test
    void pathTemplateBecomesRuntimeParameter() throws Exception {
        ObjectNode apiModel = json.createObjectNode();
        ObjectNode api = apiModel.putObject("api");
        api.put("title", "Exchange Rate API");
        api.put("baseUrl", "https://open.er-api.com");
        apiModel.putArray("authSchemes");

        ObjectNode operation = json.createObjectNode();
        operation.put("id", "latest");
        operation.put("method", "GET");
        operation.put("path", "/v6/latest/{base_code}");
        operation.putArray("parameters");
        operation.putObject("responseSchema").put("type", "object");

        String manifest = new ManifestComposer().compose(
                apiModel,
                operation,
                "Latest USD rates",
                Map.of(),
                Map.of());

        assertThat(yaml.readTree(manifest).path("spec").path("source").path("url").asText())
                .isEqualTo("https://open.er-api.com/v6/latest/{{params.base_code}}");
    }
}
