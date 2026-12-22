package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ParamSupportTest {

    @Test
    void findsOpenApiTemplateAndMissingRuntimeParam() {
        String manifest = """
                {"spec":{"source":{"url":"https://open.er-api.com/v6/latest/{base_code}",
                "query":{"latitude":"{{params.latitude}}"}}}}
                """;

        assertThat(ParamSupport.unresolved(manifest, Map.of())).containsExactly("base_code", "latitude");
        assertThat(ParamSupport.unresolved(manifest, Map.of("latitude", "55.75"))).containsExactly("base_code");
        assertThat(ParamSupport.unresolved(
                "{\"url\":\"https://open.er-api.com/v6/latest/{{params.base_code}}\"}",
                Map.of("base_code", "base=usd"))).containsExactly("base_code");
    }

    @Test
    void rewritesOpenApiTemplateToRuntimePlaceholder() {
        String rewritten = ParamSupport.rewriteTemplates(
                "https://open.er-api.com/v6/latest/{base_code}?x={{params.other}}");

        assertThat(rewritten).isEqualTo("https://open.er-api.com/v6/latest/{{params.base_code}}?x={{params.other}}");
    }

    @Test
    void resolvesCurrencyFromConnectorNameAndDoesNotGuessWhenMissing() {
        assertThat(ParamSupport.resolveFromContext("base_code", "USD", null, Map.of())).contains("USD");
        assertThat(ParamSupport.resolveFromContext("base_code", "Exchange rates", "latest rates", Map.of())).isEmpty();
        assertThat(ParamSupport.resolveFromContext("base_code", "USD", null, Map.of("base_code", "base=usd")))
                .contains("USD");
    }

    @Test
    void offersCurrencyChoices() {
        assertThat(ParamSupport.choices("base_code")).contains("USD", "EUR");
    }
}
