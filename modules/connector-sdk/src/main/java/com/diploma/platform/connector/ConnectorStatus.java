package com.diploma.platform.connector;

/**
 * Lifecycle status exposed to the runtime.
 */
public enum ConnectorStatus {
    NEW,
    STARTING,
    RUNNING,
    STOPPING,
    STOPPED,
    FAILED
}
