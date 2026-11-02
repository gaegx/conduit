package com.diploma.platform.research.github;

/**
 * Minimal GitHub Contents API client.
 */
public interface GithubClient {

    String readFile(GithubFileRef ref);

    /**
     * Create or update a file; returns HTML URL of the content (or commit).
     */
    String writeFile(GithubFileRef ref, String content, String message, String branch);
}
