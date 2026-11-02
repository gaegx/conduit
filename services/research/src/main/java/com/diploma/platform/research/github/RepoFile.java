package com.diploma.platform.research.github;

/**
 * One file to create or update in a GitHub repository.
 */
public record RepoFile(String path, String content, String commitMessageHint) {
}
