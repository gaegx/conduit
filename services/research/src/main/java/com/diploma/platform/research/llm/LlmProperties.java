package com.diploma.platform.research.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.llm")
public class LlmProperties {

    private boolean enabled;
    /** OpenRouter OpenAI-compatible base, e.g. https://openrouter.ai/api/v1 */
    private String baseUrl = "https://openrouter.ai/api/v1";
    private String apiKey = "";
    /** Legacy single model; prefer models.fast / extract / critic. */
    private String model = "deepseek/deepseek-v4.1-flash";
    private Models models = new Models();
    /** OpenRouter optional ranking headers. */
    private String httpReferer = "https://localhost";
    private String appTitle = "diploma-research";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public Models getModels() {
        return models;
    }

    public void setModels(Models models) {
        this.models = models;
    }

    public String getHttpReferer() {
        return httpReferer;
    }

    public void setHttpReferer(String httpReferer) {
        this.httpReferer = httpReferer;
    }

    public String getAppTitle() {
        return appTitle;
    }

    public void setAppTitle(String appTitle) {
        this.appTitle = appTitle;
    }

    public String resolveModel(LlmRole role) {
        return switch (role) {
            case FAST -> firstNonBlank(models.getFast(), model, "deepseek/deepseek-v4.1-flash");
            case EXTRACT -> firstNonBlank(models.getExtract(), model, "deepseek/deepseek-v4.1-flash");
            case CRITIC -> firstNonBlank(models.getCritic(), model, "deepseek/deepseek-v4.1-flash");
        };
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    public static final class Models {
        private String fast = "deepseek/deepseek-v4.1-flash";
        private String extract = "deepseek/deepseek-v4.1-flash";
        private String critic = "deepseek/deepseek-v4.1-flash";

        public String getFast() {
            return fast;
        }

        public void setFast(String fast) {
            this.fast = fast;
        }

        public String getExtract() {
            return extract;
        }

        public void setExtract(String extract) {
            this.extract = extract;
        }

        public String getCritic() {
            return critic;
        }

        public void setCritic(String critic) {
            this.critic = critic;
        }
    }
}
