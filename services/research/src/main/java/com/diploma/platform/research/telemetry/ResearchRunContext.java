package com.diploma.platform.research.telemetry;

/**
 * Correlation ids for Research → telemetry (LLM tokens / latency).
 */
public final class ResearchRunContext {

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private ResearchRunContext() {
    }

    public static void run(String connectorId, String executionId, String versionId, Runnable action) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(
                nullToEmpty(connectorId),
                nullToEmpty(executionId),
                nullToEmpty(versionId)));
        try {
            action.run();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static Scope current() {
        return CURRENT.get();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public record Scope(String connectorId, String executionId, String versionId) {
    }
}
