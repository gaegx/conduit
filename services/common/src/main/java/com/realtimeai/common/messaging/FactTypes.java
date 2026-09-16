package com.realtimeai.common.messaging;

public final class FactTypes {

    public static final String SANDBOX_STARTED = "sandbox.started";
    public static final String SANDBOX_PROGRESS = "sandbox.progress";
    public static final String SANDBOX_FINISHED = "sandbox.finished";
    public static final String SANDBOX_FAILED = "sandbox.failed";
    public static final String DEPLOY_FINISHED = "deploy.finished";
    public static final String ROLLBACK_FINISHED = "rollback.finished";
    public static final String TELEMETRY_METRIC = "telemetry.metric";
    public static final String TELEMETRY_EVENT = "telemetry.event";

    private FactTypes() {
    }
}
