package com.diploma.platform.connector;

/**
 * SPI implemented by declarative runners and AI-generated connectors.
 */
public interface DataConnector {

    void start(ConnectorContext context) throws Exception;

    void stop();

    ConnectorStatus status();
}
