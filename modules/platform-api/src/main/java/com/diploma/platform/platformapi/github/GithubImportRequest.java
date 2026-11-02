package com.diploma.platform.platformapi.github;

public record GithubImportRequest(
        String owner,
        String repo,
        String path,
        String ref
) {
    public String refOrDefault() {
        return ref == null || ref.isBlank() ? "main" : ref;
    }
}
