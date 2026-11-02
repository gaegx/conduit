package com.diploma.platform.research.github;

/**
 * Read source for Study from GitHub Contents API.
 */
public record GithubSource(
        String owner,
        String repo,
        String path,
        String ref,
        GithubSourceKind kind
) {
    public GithubFileRef toFileRef() {
        return new GithubFileRef(owner, repo, path, ref);
    }
}
