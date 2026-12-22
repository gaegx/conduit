package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class ResearchChatSupportTest {

    @Test
    void suggestsMarketSymbolsAndReadsOneSymbolFromIntent() {
        assertThat(ResearchChatSupport.contextValue("paramsHints.symbol", "Binance avg price", "average price every 5 seconds"))
                .isEmpty();
        assertThat(ResearchChatSupport.contextValue(
                "paramsHints.symbol",
                "Binance avg price",
                "Current average price for BTCUSDT every 60 seconds"))
                .contains("BTCUSDT");
        assertThat(ResearchChatSupport.choices("paramsHints.symbol", List.of(), List.of()))
                .contains("BTCUSDT", "ETHUSDT", "BNBUSDT");
    }

    @Test
    void readsRequiredParamFromDocsTextWhenGoalIsOmitted() {
        assertThat(ResearchChatSupport.contextValue(
                "paramsHints.network_id",
                "Станции Bicikelj",
                "",
                "network_id обязателен. Для Любляны network_id = bicikelj."))
                .contains("bicikelj");
    }

    @Test
    void keepsResearchOptionsAsChoices() {
        assertThat(ResearchChatSupport.choices("transportHint", List.of("http", "websocket"), List.of()))
                .containsExactly("http", "websocket");
    }
}
