package com.diploma.platform.platformapi.github;

public record GithubExportRequest(
        String owner,
        String repo,
        String branch,
        String pathPrefix
) {
    public String branchOrDefault() {
        return branch == null || branch.isBlank() ? "main" : branch;
    }

    public String pathPrefixOrDefault() {
        if (pathPrefix == null || pathPrefix.isBlank()) {
            return "connectors";
        }
        return pathPrefix.replaceAll("^/+|/+$", "");
    }
}
