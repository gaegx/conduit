package com.diploma.platform.research.github;

/**
 * Connector artifact package written to GitHub.
 * <ul>
 *   <li>{@link #MANIFEST} — MVP: manifest.yaml + api-model.json + README</li>
 *   <li>{@link #JAVA_SDK} — generates a Java/SDK project and package digest</li>
 * </ul>
 */
public enum ConnectorPackageKind {
    MANIFEST,
    JAVA_SDK
}
