package com.diploma.platform.connector;

/**
 * Classifies connector failures for metrics and retry policy.
 */
public enum ConnectorErrorClass {
    AUTH,
    RATE_LIMIT,
    UPSTREAM_4XX,
    UPSTREAM_5XX,
    NETWORK,
    CONFIG,
    UNKNOWN
}
