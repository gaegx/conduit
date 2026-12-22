package com.diploma.platform.research.fetch;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * HTTP GET with SSRF validation, bounded redirects, timeout, and body size limit.
 */
@Component
public class SsrfGuardedUrlFetcher implements UrlFetcher {

    static final int MAX_REDIRECTS = 3;
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);

    private final SsrfGuard guard;
    private final HttpClient httpClient;

    public SsrfGuardedUrlFetcher() {
        this(new SsrfGuard());
    }

    SsrfGuardedUrlFetcher(SsrfGuard guard) {
        this.guard = guard;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
    }

    @Override
    public String fetchText(String url) {
        URI current;
        try {
            current = guard.validate(url);
        } catch (SsrfBlockedException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to fetch URL: " + e.getMessage());
        }
        try {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                HttpRequest request = HttpRequest.newBuilder(current)
                        .timeout(REQUEST_TIMEOUT)
                        .GET()
                        .header("Accept", "application/json, application/yaml, text/yaml, text/plain, */*")
                        .build();
                HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    if (hop == MAX_REDIRECTS) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Too many redirects");
                    }
                    String location = response.headers().firstValue("Location")
                            .orElseThrow(() -> new ResponseStatusException(
                                    HttpStatus.BAD_GATEWAY, "Redirect missing Location"));
                    current = guard.validate(current.resolve(location).toString());
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_GATEWAY, "Fetch failed with HTTP " + status);
                }
                byte[] body = response.body() == null ? new byte[0] : response.body();
                if (body.length > MAX_BODY_BYTES) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Fetch body exceeds 2 MiB");
                }
                String text = new String(body, StandardCharsets.UTF_8);
                if (text.isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Fetch returned empty body");
                }
                return text;
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Too many redirects");
        } catch (SsrfBlockedException | ResponseStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Fetch interrupted");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to fetch URL: " + e.getMessage());
        }
    }
}
