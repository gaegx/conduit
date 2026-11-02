package com.diploma.platform.connector;

/**
 * Callback implemented by the runner to forward events to the platform bus.
 */
@FunctionalInterface
public interface EventEmitter {

    void emit(ConnectorEvent event);
}
