package com.diploma.platform.platformapi.github;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class GithubContentsClient {

    private final GithubProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GithubContentsClient(GithubProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
                .baseUrl(trimSlash(properties.getApiBaseUrl()))
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    public String readFile(String owner, String repo, String path, String ref) {
        require(owner, repo, path);
        String uri = UriComponentsBuilder
                .fromPath("/repos/{owner}/{repo}/contents/{path}")
                .queryParam("ref", ref)
                .buildAndExpand(owner, repo, trimLeadingSlash(path))
                .toUriString();
        try {
            String body = get(uri);
            JsonNode tree = objectMapper.readTree(body);
            if (!"file".equals(tree.path("type").asText())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GitHub path is not a file");
            }
            String content = tree.path("content").asText(null);
            if (content == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub content missing");
            }
            String compact = content.replaceAll("\\s", "");
            return new String(Base64.getDecoder().decode(compact), StandardCharsets.UTF_8);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RestClientResponseException e) {
            throw mapError("read", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub read failed: " + e.getMessage());
        }
    }

    public String writeFile(String owner, String repo, String path, String branch, String content, String message) {
        require(owner, repo, path);
        if (!properties.hasToken()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub export requires app.github.token / APP_GITHUB_TOKEN");
        }
        String normalizedPath = trimLeadingSlash(path);
        String sha = findSha(owner, repo, normalizedPath, branch);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message", message);
        payload.put("content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        payload.put("branch", branch);
        if (sha != null) {
            payload.put("sha", sha);
        }
        String uri = UriComponentsBuilder
                .fromPath("/repos/{owner}/{repo}/contents/{path}")
                .buildAndExpand(owner, repo, normalizedPath)
                .toUriString();
        try {
            String body = restClient.put()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + properties.getToken())
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            JsonNode tree = objectMapper.readTree(body);
            String htmlUrl = tree.path("content").path("html_url").asText(null);
            if (htmlUrl == null || htmlUrl.isBlank()) {
                htmlUrl = tree.path("commit").path("html_url").asText(null);
            }
            return htmlUrl;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RestClientResponseException e) {
            throw mapError("write", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub write failed: " + e.getMessage());
        }
    }

    private String findSha(String owner, String repo, String path, String branch) {
        String uri = UriComponentsBuilder
                .fromPath("/repos/{owner}/{repo}/contents/{path}")
                .queryParam("ref", branch)
                .buildAndExpand(owner, repo, path)
                .toUriString();
        try {
            return objectMapper.readTree(get(uri)).path("sha").asText(null);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return null;
            }
            throw mapError("stat", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub stat failed: " + e.getMessage());
        }
    }

    private String get(String uri) {
        var spec = restClient.get().uri(uri);
        if (properties.hasToken()) {
            spec = spec.header("Authorization", "Bearer " + properties.getToken());
        }
        return spec.retrieve().body(String.class);
    }

    private static void require(String owner, String repo, String path) {
        if (blank(owner) || blank(repo) || blank(path)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GitHub owner, repo, and path are required");
        }
    }

    private static ResponseStatusException mapError(String action, RestClientResponseException e) {
        HttpStatus status = HttpStatus.BAD_GATEWAY;
        if (e.getStatusCode().value() == 401 || e.getStatusCode().value() == 403) {
            status = HttpStatus.UNAUTHORIZED;
        } else if (e.getStatusCode().value() == 404) {
            status = HttpStatus.NOT_FOUND;
        }
        return new ResponseStatusException(status, "GitHub " + action + " failed: HTTP " + e.getStatusCode().value());
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://api.github.com";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String trimLeadingSlash(String path) {
        return path.startsWith("/") ? path.substring(1) : path;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
