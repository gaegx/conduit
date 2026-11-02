package com.diploma.platform.events;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum EventType {
    RESEARCH_START("research.start"),
    RESEARCH_FINISHED("research.finished"),
    SANDBOX_START("sandbox.start"),
    TESTS_RUN("tests.run"),
    DEPLOY("deploy"),
    STOP("stop"),
    ROLLBACK("rollback"),
    SANDBOX_STARTED("sandbox.started"),
    SANDBOX_PROGRESS("sandbox.progress"),
    SANDBOX_FINISHED("sandbox.finished"),
    SANDBOX_FAILED("sandbox.failed"),
    DEPLOY_FINISHED("deploy.finished"),
    ROLLBACK_FINISHED("rollback.finished"),
    TELEMETRY_METRIC("telemetry.metric"),
    TELEMETRY_EVENT("telemetry.event");

    private final String wireValue;

    EventType(String wireValue) {
        this.wireValue = wireValue;
    }

    @JsonValue
    public String wireValue() {
        return wireValue;
    }

    @JsonCreator
    public static EventType fromWireValue(String value) {
        for (EventType type : values()) {
            if (type.wireValue.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown event type: " + value);
    }
}
