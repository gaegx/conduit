package com.diploma.platform.platformapi.connector;

import java.util.UUID;

public interface PipelineStarter {

    UUID start(UUID connectorId);
}
