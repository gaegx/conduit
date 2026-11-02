package com.diploma.platform.research.github;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory GitHub client for unit tests.
 */
public class InMemoryGithubClient implements GithubClient {

    private final Map<String, String> files = new ConcurrentHashMap<>();
    private final List<String> writes = new ArrayList<>();

    @Override
    public String readFile(GithubFileRef ref) {
        String key = key(ref.owner(), ref.repo(), ref.path(), ref.refOrDefault());
        String content = files.get(key);
        if (content == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "missing " + key);
        }
        return content;
    }

    @Override
    public String writeFile(GithubFileRef ref, String content, String message, String branch) {
        String key = key(ref.owner(), ref.repo(), ref.path(), branch);
        files.put(key, content);
        writes.add(key);
        return "https://github.com/" + ref.owner() + "/" + ref.repo() + "/blob/" + branch + "/" + ref.path();
    }

    public void put(String owner, String repo, String path, String ref, String content) {
        files.put(key(owner, repo, path, ref), content);
    }

    public String get(String owner, String repo, String path, String branch) {
        return files.get(key(owner, repo, path, branch));
    }

    public List<String> writes() {
        return List.copyOf(writes);
    }

    private static String key(String owner, String repo, String path, String ref) {
        return owner + "/" + repo + "@" + ref + ":" + path;
    }
}
