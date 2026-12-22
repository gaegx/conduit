package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class ManifestReviewerTest {

    private final ManifestReviewer reviewer = new ManifestReviewer();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsRunnableHttpManifest() {
        ObjectNode manifest = mapper.createObjectNode();
        ObjectNode spec = manifest.putObject("spec");
        spec.put("transport", "http");
        spec.putObject("source").put("url", "https://example.com");
        spec.putObject("auth").put("type", "none");
        spec.putObject("output").put("topic", "t");

        assertThat(reviewer.review(manifest).passed()).isTrue();
    }

    @Test
    void rejectsQualityRatioOutsideUnitInterval() {
        ObjectNode manifest = mapper.createObjectNode();
        ObjectNode spec = manifest.putObject("spec");
        spec.put("transport", "webhook");
        spec.putObject("auth").put("type", "none");
        spec.putObject("output").put("topic", "t");
        spec.putObject("quality").put("minSuccessRatio", 1.5);

        ManifestReviewer.ReviewResult result = reviewer.review(manifest);
        assertThat(result.passed()).isFalse();
        assertThat(result.findings()).anyMatch(finding -> finding.contains("minSuccessRatio"));
    }
}
