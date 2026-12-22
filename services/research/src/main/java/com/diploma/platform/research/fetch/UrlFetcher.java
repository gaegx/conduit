package com.diploma.platform.research.fetch;

@FunctionalInterface
public interface UrlFetcher {

    String fetchText(String url);
}
