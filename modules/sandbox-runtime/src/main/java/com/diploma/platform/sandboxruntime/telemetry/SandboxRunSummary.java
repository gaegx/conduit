package com.diploma.platform.sandboxruntime.telemetry;

/**
 * Runner-emitted sandbox poll summary parsed from container stdout.
 */
public record SandboxRunSummary(
        long requests,
        long successes,
        long errors,
        double successRatio,
        double errorRate) {
}
