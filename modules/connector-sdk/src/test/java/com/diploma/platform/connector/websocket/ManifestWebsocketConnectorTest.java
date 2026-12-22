package com.diploma.platform.connector.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorMode;
import com.diploma.platform.connector.ConnectorStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class ManifestWebsocketConnectorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void receivesMessageAfterSubscribeAndRecordsSuccess() throws Exception {
        CountDownLatch subscribed = new CountDownLatch(1);
        AtomicReference<String> subscribeFrame = new AtomicReference<>();
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            Thread serverThread = new Thread(() -> serve(server, subscribeFrame, subscribed), "ws-test-server");
            serverThread.setDaemon(true);
            serverThread.start();

            ManifestWebsocketConnector connector = new ManifestWebsocketConnector();
            List<ConnectorEvent> events = new ArrayList<>();
            connector.start(context(events, server.getLocalPort()));
            assertThat(subscribed.await(5, TimeUnit.SECONDS)).isTrue();
            waitFor(() -> connector.pollMetrics().successes() >= 1, 5_000);

            assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);
            assertThat(subscribeFrame.get()).contains("quotes");
            assertThat(connector.pollMetrics().successes()).isGreaterThanOrEqualTo(1);
            assertThat(events).isNotEmpty();
            assertThat(events.getFirst().payload()).containsEntry("price", 42);
            connector.stop();
        }
    }

    private void serve(ServerSocket server, AtomicReference<String> subscribeFrame, CountDownLatch subscribed) {
        try (Socket socket = server.accept()) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String request = readHttpHeader(in);
            String key = header(request, "Sec-WebSocket-Key");
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            out.write(("HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String subscribe = readTextFrame(in);
            subscribeFrame.set(subscribe);
            subscribed.countDown();
            writeTextFrame(out, "{\"price\":42}");
            Thread.sleep(500);
        } catch (Exception ignored) {
            subscribed.countDown();
        }
    }

    private ConnectorContext context(List<ConnectorEvent> events, int port) {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("apiVersion", "connector.diploma/v1");
        ObjectNode spec = manifest.putObject("spec");
        spec.put("transport", "websocket");
        ObjectNode source = spec.putObject("source");
        source.put("url", "ws://127.0.0.1:" + port + "/stream");
        ObjectNode subscribe = source.putObject("subscribe");
        subscribe.put("type", "subscribe");
        subscribe.putObject("payload").put("channel", "quotes");
        spec.putObject("auth").put("type", "none");
        spec.putObject("output").put("topic", "quotes.raw");
        ObjectNode map = spec.putObject("map");
        map.put("eventType", "quote");
        map.putObject("fields").put("price", "$.price");

        return new ConnectorContext() {
            @Override public String connectorId() { return "ws-1"; }
            @Override public String executionId() { return "exec-1"; }
            @Override public String versionId() { return "ver-1"; }
            @Override public ConnectorMode mode() { return ConnectorMode.SANDBOX; }
            @Override public com.fasterxml.jackson.databind.JsonNode config() { return manifest; }
            @Override public Map<String, String> params() { return Map.of(); }
            @Override public com.diploma.platform.connector.SecretsProvider secrets() {
                return ref -> Optional.empty();
            }
            @Override public com.diploma.platform.connector.EventEmitter events() { return events::add; }
            @Override public com.diploma.platform.connector.MetricEmitter metrics() {
                return new com.diploma.platform.connector.MetricEmitter() {
                    @Override public void count(String name, long delta, Map<String, String> tags) {}
                    @Override public void gauge(String name, double value, Map<String, String> tags) {}
                    @Override public void timing(String name, long durationMs, Map<String, String> tags) {}
                };
            }
        };
    }

    private static void waitFor(java.util.function.BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
    }

    private static String readHttpHeader(InputStream in) throws Exception {
        StringBuilder header = new StringBuilder();
        int prev = 0;
        int cur;
        while ((cur = in.read()) != -1) {
            header.append((char) cur);
            if (prev == '\n' && cur == '\n') {
                break;
            }
            if (cur != '\r') {
                prev = cur;
            }
        }
        return header.toString();
    }

    private static String header(String request, String name) {
        for (String line : request.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        throw new IllegalStateException("Missing header " + name);
    }

    private static String readTextFrame(InputStream in) throws Exception {
        int b0 = in.read();
        int b1 = in.read();
        int len = b1 & 0x7F;
        byte[] mask = in.readNBytes(4);
        byte[] payload = in.readNBytes(len);
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (payload[i] ^ mask[i % 4]);
        }
        return new String(payload, StandardCharsets.UTF_8);
    }

    private static void writeTextFrame(OutputStream out, String text) throws Exception {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        out.write(0x81);
        out.write(payload.length);
        out.write(payload);
        out.flush();
    }
}
