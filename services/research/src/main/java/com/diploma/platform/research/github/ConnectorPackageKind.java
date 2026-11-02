package com.diploma.platform.research.github;

/**
 * Connector artifact package written to GitHub.
 * <ul>
 *   <li>{@link #MANIFEST} — MVP: manifest.yaml + api-model.json + README</li>
 *   <li>{@link #JAVA_SDK} — reserved; generates Java/SDK project (not implemented yet)</li>
 * </ul>
 */
public enum ConnectorPackageKind {
    MANIFEST,
    JAVA_SDK
}
