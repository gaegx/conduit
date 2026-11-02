package com.diploma.platform.platformapi.config;

import com.diploma.platform.platformapi.artifact.ArtifactProperties;
import com.diploma.platform.platformapi.github.GithubProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({ArtifactProperties.class, GithubProperties.class})
public class AppConfig {
}
