package com.diploma.platform.sandboxruntime.docker;

import java.time.Duration;

public interface SandboxExecutor {

    String start(SandboxSpec spec);

    void stop(String instanceId);

    /**
     * Blocks until the container exits or {@code timeout} elapses.
     *
     * @return container exit code
     */
    int waitForExit(String instanceId, Duration timeout);

    /**
     * Reads container stdout/stderr. Call after {@link #waitForExit} and before {@link #stop}.
     */
    default String readLogs(String instanceId) {
        return "";
    }
}
