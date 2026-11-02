package com.diploma.platform.research.config;

import com.diploma.platform.research.llm.LlmProperties;
import com.diploma.platform.research.github.GithubProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({LlmProperties.class, GithubProperties.class})
public class AppConfig {
}
