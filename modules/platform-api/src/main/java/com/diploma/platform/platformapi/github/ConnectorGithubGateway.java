package com.diploma.platform.platformapi.github;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * GitHub is collaboration/export only — never the runtime source of truth.
 * See docs/design/connector-artifact-trust.md.
 */
@Service
public class ConnectorGithubGateway {

    private final GithubContentsClient github;

    public ConnectorGithubGateway(GithubContentsClient github) {
        this.github = github;
    }

    public GithubExportResponse exportManifestPackage(
            GithubExportRequest request,
            String connectorSlug,
            byte[] manifestBytes,
            String contentDigest) {
        if (request == null || blank(request.owner()) || blank(request.repo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "owner and repo are required");
        }
        String prefix = request.pathPrefixOrDefault();
        String branch = request.branchOrDefault();
        String base = prefix + "/" + connectorSlug;
        String yaml = new String(manifestBytes, StandardCharsets.UTF_8);
        String readme = """
                # %s

                Exported from platform (contentDigest: `%s`).

                This GitHub copy is for collaboration only. Runtime deploy uses the platform artifact store.
                Re-import creates a **new** connector version and requires pipeline approval.
                """.formatted(connectorSlug, contentDigest);

        List<String> paths = new ArrayList<>();
        List<String> urls = new ArrayList<>();

        paths.add(base + "/manifest.yaml");
        urls.add(github.writeFile(
                request.owner(), request.repo(), base + "/manifest.yaml", branch, yaml,
                "chore(connectors): export " + connectorSlug + " manifest"));

        paths.add(base + "/README.md");
        urls.add(github.writeFile(
                request.owner(), request.repo(), base + "/README.md", branch, readme,
                "chore(connectors): export " + connectorSlug + " readme"));

        return new GithubExportResponse(
                request.owner(),
                request.repo(),
                branch,
                paths,
                urls.isEmpty() ? null : urls.getFirst(),
                contentDigest);
    }

    public String readManifestYaml(GithubImportRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Import body is required");
        }
        return github.readFile(request.owner(), request.repo(), request.path(), request.refOrDefault());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
