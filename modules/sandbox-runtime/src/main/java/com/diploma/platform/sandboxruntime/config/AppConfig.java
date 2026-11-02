package com.diploma.platform.sandboxruntime.config;

import com.diploma.platform.sandboxruntime.artifact.ArtifactProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ArtifactProperties.class)
public class AppConfig {
}
