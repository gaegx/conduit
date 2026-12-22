package com.diploma.platform.research.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class WebsocketDocsFinderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void findsStreamUrlInSiblingWebsocketDocs() {
        ObjectNode operation = mapper.createObjectNode();
        operation.put("id", "getCurrentAveragePrice");
        operation.put("path", "/api/v3/avgPrice");
        operation.put("summary", "Current average price for a symbol");

        Map<String, String> pages = Map.of(
                "https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/rest-api.md",
                "# Rest API\n\nGET /api/v3/avgPrice\n",
                "https://api.github.com/repos/binance/binance-spot-api-docs/contents?ref=master",
                """
                        [
                          {"name":"rest-api.md","download_url":"https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/rest-api.md"},
                          {"name":"web-socket-streams.md","download_url":"https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/web-socket-streams.md"}
                        ]
                        """,
                "https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/web-socket-streams.md",
                """
                        # WebSocket Streams
                        - The base endpoint is: **wss://stream.binance.com:9443** or **wss://stream.binance.com:443**.
                        - Raw streams are accessed at **/ws/<streamName>**
                        - All symbols for streams are **lowercase**

                        ## Average Price
                        **Stream Name:** <symbol>@avgPrice
                        **Payload:**
                        ```javascript
                        {
                          "e": "avgPrice",
                          "s": "BTCUSDT",
                          "i": "5m",
                          "w": "25776.86000000",
                          "T": 1693907032213
                        }
                        ```
                        """);

        WebsocketDocsFinder finder = new WebsocketDocsFinder(pages::get, mapper);
        var found = finder.find(
                "https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/rest-api.md",
                pages.get("https://raw.githubusercontent.com/binance/binance-spot-api-docs/master/rest-api.md"),
                operation,
                Map.of("symbol", "BTCUSDT"),
                "average price every 5 seconds");

        assertThat(found).isPresent();
        assertThat(found.get().url()).isEqualTo("wss://stream.binance.com:9443/ws/btcusdt@avgPrice");
        assertThat(found.get().channel()).isEqualTo("btcusdt@avgPrice");
        assertThat(found.get().responseSchema().path("properties").has("w")).isTrue();
    }
}
