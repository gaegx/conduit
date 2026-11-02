package com.diploma.platform.research.api;

import java.util.Map;

import com.diploma.platform.research.github.GithubPublish;
import com.diploma.platform.research.github.GithubSource;
import com.diploma.platform.research.ResearchAnswer;

/**
 * Study / Research request — see docs/design/research-service.md and research-service-internals.md.
 */
public record StudyRequest(
        String sourceUrl,
        String openapiUrl,
        String openapiInline,
        String docsText,
        GithubSource githubSource,
        GithubPublish githubPublish,
        String userIntent,
        Map<String, String> paramsHints,
        Map<String, String> credentialsHints,
        String transportHint,
        String pollingIntervalHint,
        String selectedOperationId,
        Map<String, ResearchAnswer> answers
) {
    /** Backward-compatible ctor used by existing tests. */
    public StudyRequest(
            String sourceUrl,
            String openapiUrl,
            String openapiInline,
            String docsText,
            GithubSource githubSource,
            GithubPublish githubPublish,
            String userIntent,
            Map<String, String> paramsHints,
            Map<String, String> credentialsHints) {
        this(
                sourceUrl,
                openapiUrl,
                openapiInline,
                docsText,
                githubSource,
                githubPublish,
                userIntent,
                paramsHints,
                credentialsHints,
                null,
                null,
                null,
                null);
    }
}
