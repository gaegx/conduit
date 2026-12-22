package com.diploma.platform.connector;

import com.diploma.platform.connector.http.PollMetricsSnapshot;

/**
 * Connectors that expose sandbox counters for successRatio / errorRate.
 */
public interface RunMetrics {

    PollMetricsSnapshot pollMetrics();
}
