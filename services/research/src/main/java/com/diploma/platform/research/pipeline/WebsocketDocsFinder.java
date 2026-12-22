package com.diploma.platform.research.pipeline;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.diploma.platform.research.fetch.UrlFetcher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class WebsocketDocsFinder {

    private static final Pattern WSS = Pattern.compile("wss://[^\\s`\"'<>*]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern STREAM_TEMPLATE = Pattern.compile(
            "(?i)(?:<|\\{)?symbol(?:>|\\})?@([A-Za-z0-9_]+)");
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[[^\\]]*]\\(([^)]+)\\)");
    private static final Pattern GITHUB_RAW = Pattern.compile(
            "^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$");
    private static final Pattern GITHUB_BLOB = Pattern.compile(
            "^https://github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$");
    private static final List<String> SIBLING_NAMES = List.of(
            "web-socket-streams.md",
            "websocket-streams.md",
            "websocket.md",
            "websockets.md");

    private final UrlFetcher fetcher;
    private final ObjectMapper mapper;

    public WebsocketDocsFinder(UrlFetcher fetcher, ObjectMapper mapper) {
        this.fetcher = fetcher;
        this.mapper = mapper;
    }

    public Optional<Found> find(
            String sourceUrl,
            String docsText,
            JsonNode operation,
            Map<String, String> params,
            String userIntent) {
        List<String> texts = new ArrayList<>();
        if (docsText != null && !docsText.isBlank()) {
            texts.add(docsText);
        }
        for (String related : relatedDocs(sourceUrl, docsText)) {
            String body = fetchQuietly(related);
            if (body != null && !body.isBlank()) {
                texts.add(body);
            }
        }
        String combined = String.join("\n", texts);
        if (combined.isBlank()) {
            return Optional.empty();
        }
        String base = firstBase(combined);
        String stream = matchStream(combined, operation, userIntent, params);
        if (base == null || stream == null) {
            return Optional.empty();
        }
        String url = base.endsWith("/") ? base + "ws/" + stream : base + "/ws/" + stream;
        if (!combined.toLowerCase(Locale.ROOT).contains("/ws/")) {
            url = base;
        }
        return Optional.of(new Found(url, stream, payloadSchema(combined, stream)));
    }

    private List<String> relatedDocs(String sourceUrl, String docsText) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        if (docsText != null) {
            Matcher links = MARKDOWN_LINK.matcher(docsText);
            while (links.find()) {
                String href = links.group(1).trim();
                if (looksLikeWebsocketDoc(href) && sourceUrl != null) {
                    urls.add(URI.create(sourceUrl).resolve(href).toString());
                }
            }
        }
        GithubDoc github = githubDoc(sourceUrl);
        if (github != null) {
            String listing = fetchQuietly(
                    "https://api.github.com/repos/" + github.owner + "/" + github.repo + "/contents?ref=" + github.ref);
            if (listing != null) {
                try {
                    JsonNode files = mapper.readTree(listing);
                    if (files.isArray()) {
                        for (JsonNode file : files) {
                            String name = file.path("name").asText("");
                            String download = file.path("download_url").asText("");
                            if (looksLikeWebsocketDoc(name) && !download.isBlank()) {
                                urls.add(download);
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // Directory listing is optional; sibling names below still apply.
                }
            }
            String dir = github.path.contains("/") ? github.path.substring(0, github.path.lastIndexOf('/') + 1) : "";
            for (String name : SIBLING_NAMES) {
                urls.add("https://raw.githubusercontent.com/" + github.owner + "/" + github.repo + "/"
                        + github.ref + "/" + dir + name);
            }
        }
        urls.remove(sourceUrl);
        return List.copyOf(urls);
    }

    private String matchStream(String docs, JsonNode operation, String userIntent, Map<String, String> params) {
        Set<String> suffixes = new LinkedHashSet<>();
        Matcher templates = STREAM_TEMPLATE.matcher(docs);
        while (templates.find()) {
            suffixes.add(templates.group(1));
        }
        if (suffixes.isEmpty()) {
            return null;
        }
        String haystack = ((operation == null ? "" : operation.path("path").asText("") + " "
                + operation.path("id").asText("") + " "
                + operation.path("summary").asText("")) + " " + (userIntent == null ? "" : userIntent))
                .toLowerCase(Locale.ROOT);
        String best = null;
        int bestScore = 0;
        for (String suffix : suffixes) {
            int score = haystack.contains(suffix.toLowerCase(Locale.ROOT)) ? 2 : 0;
            if (score > bestScore) {
                bestScore = score;
                best = suffix;
            }
        }
        if (best == null || bestScore == 0) {
            return null;
        }
        String symbol = params == null ? null : params.get("symbol");
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        if (docs.toLowerCase(Locale.ROOT).contains("lowercase")) {
            symbol = symbol.toLowerCase(Locale.ROOT);
        }
        return symbol + "@" + best;
    }

    private ObjectNode payloadSchema(String docs, String stream) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        String suffix = stream.contains("@") ? stream.substring(stream.indexOf('@') + 1) : stream;
        int at = docs.toLowerCase(Locale.ROOT).indexOf(suffix.toLowerCase(Locale.ROOT));
        String section = at >= 0 ? docs.substring(at, Math.min(docs.length(), at + 1200)) : docs;
        Matcher keys = Pattern.compile("\"([A-Za-z][A-Za-z0-9_]*)\"\\s*:").matcher(section);
        while (keys.find()) {
            properties.putObject(keys.group(1)).put("type", "string");
        }
        return schema;
    }

    private static String firstBase(String docs) {
        Matcher matcher = WSS.matcher(docs);
        while (matcher.find()) {
            String url = matcher.group().replaceAll("[.,;]+$", "");
            URI uri = URI.create(url);
            if (uri.getPath() == null || uri.getPath().isBlank() || "/".equals(uri.getPath())) {
                return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            }
        }
        return null;
    }

    private String fetchQuietly(String url) {
        try {
            return fetcher.fetchText(url);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static boolean looksLikeWebsocketDoc(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("websocket") || lower.contains("web-socket") || lower.contains("wss");
    }

    private static GithubDoc githubDoc(String sourceUrl) {
        if (sourceUrl == null) {
            return null;
        }
        Matcher raw = GITHUB_RAW.matcher(sourceUrl);
        if (raw.matches()) {
            return new GithubDoc(raw.group(1), raw.group(2), raw.group(3), raw.group(4));
        }
        Matcher blob = GITHUB_BLOB.matcher(sourceUrl);
        if (blob.matches()) {
            return new GithubDoc(blob.group(1), blob.group(2), blob.group(3), blob.group(4));
        }
        return null;
    }

    public record Found(String url, String channel, ObjectNode responseSchema) {
    }

    private record GithubDoc(String owner, String repo, String ref, String path) {
    }
}
