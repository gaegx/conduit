package com.diploma.platform.research.github;

/**
 * Reference to a file in a GitHub repository.
 */
public record GithubFileRef(
        String owner,
        String repo,
        String path,
        String ref
) {
    public String refOrDefault() {
        return ref == null || ref.isBlank() ? "main" : ref;
    }
}
