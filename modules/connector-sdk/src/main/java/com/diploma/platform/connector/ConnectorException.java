package com.diploma.platform.connector;

/**
 * Checked failure with a stable error class for runtime handling.
 */
public class ConnectorException extends Exception {

    private final ConnectorErrorClass errorClass;

    public ConnectorException(ConnectorErrorClass errorClass, String message) {
        super(message);
        this.errorClass = errorClass;
    }

    public ConnectorException(ConnectorErrorClass errorClass, String message, Throwable cause) {
        super(message, cause);
        this.errorClass = errorClass;
    }

    public ConnectorErrorClass errorClass() {
        return errorClass;
    }
}
