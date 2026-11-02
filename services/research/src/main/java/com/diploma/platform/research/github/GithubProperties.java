package com.diploma.platform.research.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.github")
public class GithubProperties {

    /**
     * Personal access token or GitHub App installation token.
     * Required for private repos and for publish.
     */
    private String token = "";

    private String apiBaseUrl = "https://api.github.com";

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getApiBaseUrl() {
        return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = apiBaseUrl;
    }

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }
}
