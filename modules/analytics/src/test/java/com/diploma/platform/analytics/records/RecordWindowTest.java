package com.diploma.platform.analytics.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class RecordWindowTest {

    @Test
    void minuteHourAndDayLookBackFromNow() {
        Instant now = Instant.parse("2026-12-20T12:00:00Z");

        assertThat(RecordWindow.parse("minute").start(now)).isEqualTo(now.minus(Duration.ofMinutes(1)));
        assertThat(RecordWindow.parse("hour").start(now)).isEqualTo(now.minus(Duration.ofHours(1)));
        assertThat(RecordWindow.parse("day").start(now)).isEqualTo(now.minus(Duration.ofDays(1)));
    }

    @Test
    void rejectsUnknownWindow() {
        assertThatThrownBy(() -> RecordWindow.parse("week"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
