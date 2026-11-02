package com.diploma.platform.connector;

import java.util.Map;

/**
 * Callback for numeric telemetry; runtime maps to TELEMETRY_METRIC.
 */
public interface MetricEmitter {

    void count(String name, long delta, Map<String, String> tags);

    void gauge(String name, double value, Map<String, String> tags);

    void timing(String name, long durationMs, Map<String, String> tags);

    default void count(String name, long delta) {
        count(name, delta, Map.of());
    }

    default void gauge(String name, double value) {
        gauge(name, value, Map.of());
    }

    default void timing(String name, long durationMs) {
        timing(name, durationMs, Map.of());
    }
}
