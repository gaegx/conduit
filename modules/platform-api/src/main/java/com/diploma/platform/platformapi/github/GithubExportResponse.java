package com.diploma.platform.platformapi.github;

import java.util.List;

public record GithubExportResponse(
        String owner,
        String repo,
        String branch,
        List<String> paths,
        String primaryUrl,
        String contentDigest
) {
}
