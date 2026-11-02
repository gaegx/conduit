package com.diploma.platform.research.gap;

import java.util.List;

import com.diploma.platform.research.GapCode;

public record DetectedGap(
        GapCode code,
        String detail,
        List<String> options
) {
    public DetectedGap(GapCode code, String detail) {
        this(code, detail, List.of());
    }
}
