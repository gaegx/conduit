package com.diploma.platform.research.github;

/**
 * Where to publish a studied connector package.
 *
 * {@code packageKind} defaults to {@link ConnectorPackageKind#MANIFEST}.
 * {@link ConnectorPackageKind#JAVA_SDK} is reserved for future codegen.
 */
public record GithubPublish(
        String owner,
        String repo,
        String branch,
        String pathPrefix,
        ConnectorPackageKind packageKind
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

    public ConnectorPackageKind packageKindOrDefault() {
        return packageKind == null ? ConnectorPackageKind.MANIFEST : packageKind;
    }
}
