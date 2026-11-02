package com.diploma.platform.research;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResearchQuestion(
        String id,
        GapCode gap,
        String kind,
        String prompt,
        List<String> options,
        List<String> suggestedAnswers,
        boolean required,
        Target target
) {
    public record Target(String field) {
    }
}
