package com.diploma.platform.analytics.records;

import java.time.Duration;
import java.time.Instant;

public enum RecordWindow {
    MINUTE(Duration.ofMinutes(1)),
    HOUR(Duration.ofHours(1)),
    DAY(Duration.ofDays(1));

    private final Duration lookback;

    RecordWindow(Duration lookback) {
        this.lookback = lookback;
    }

    public Instant start(Instant now) {
        return now.minus(lookback);
    }

    public static RecordWindow parse(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("window is required");
        }
        return switch (raw.trim().toLowerCase()) {
            case "minute" -> MINUTE;
            case "hour" -> HOUR;
            case "day" -> DAY;
            default -> throw new IllegalArgumentException("window must be minute, hour, or day");
        };
    }
}
