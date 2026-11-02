package com.diploma.platform.research.github;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConnectorPublisher {

    private final GithubClient githubClient;
    private final Map<ConnectorPackageKind, ConnectorPackageBuilder> builders;

    public ConnectorPublisher(GithubClient githubClient, List<ConnectorPackageBuilder> builders) {
        this.githubClient = githubClient;
        this.builders = new EnumMap<>(ConnectorPackageKind.class);
        for (ConnectorPackageBuilder builder : builders) {
            this.builders.put(builder.kind(), builder);
        }
    }

    public PublishResult publish(GithubPublish target, String connectorId, JsonNode apiModel, String manifestYaml) {
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "githubPublish is required");
        }
        if (blank(target.owner()) || blank(target.repo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "githubPublish.owner and repo are required");
        }
        if (blank(connectorId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connector id is required for publish");
        }

        ConnectorPackageKind kind = target.packageKindOrDefault();
        ConnectorPackageBuilder builder = builders.get(kind);
        if (builder == null) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "No package builder for " + kind);
        }

        String prefix = target.pathPrefixOrDefault();
        String branch = target.branchOrDefault();
        List<RepoFile> files = builder.build(connectorId, apiModel, manifestYaml);
        List<String> urls = new ArrayList<>();
        List<String> paths = new ArrayList<>();

        for (RepoFile file : files) {
            String repoPath = prefix + "/" + file.path();
            String message = "chore(connectors): publish " + connectorId + " (" + file.commitMessageHint() + ")";
            String url = githubClient.writeFile(
                    new GithubFileRef(target.owner(), target.repo(), repoPath, branch),
                    file.content(),
                    message,
                    branch);
            paths.add(repoPath);
            if (url != null) {
                urls.add(url);
            }
        }

        return new PublishResult(
                kind,
                target.owner(),
                target.repo(),
                branch,
                paths,
                urls.isEmpty() ? null : urls.getFirst());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    public record PublishResult(
            ConnectorPackageKind packageKind,
            String owner,
            String repo,
            String branch,
            List<String> paths,
            String primaryUrl
    ) {
    }
}
