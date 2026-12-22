package com.diploma.platform.connector.http;

/**
 * Immutable poll counters collected by {@link ManifestHttpConnector}.
 *
 * <p>Success means HTTP status &lt; 400 and an event was emitted. Any poll exception
 * (network, 4xx, 5xx, 429, parse, auth, config) is an error.
 */
public record PollMetricsSnapshot(long requests, long successes, long errors) {

    public static PollMetricsSnapshot empty() {
        return new PollMetricsSnapshot(0, 0, 0);
    }

    public double successRatio() {
        return requests == 0 ? 0.0 : (double) successes / (double) requests;
    }

    public double errorRate() {
        return requests == 0 ? 1.0 : (double) errors / (double) requests;
    }
}
