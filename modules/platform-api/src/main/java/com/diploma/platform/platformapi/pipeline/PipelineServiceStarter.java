package com.diploma.platform.platformapi.pipeline;

import java.util.UUID;

import com.diploma.platform.platformapi.connector.PipelineStarter;

import org.springframework.stereotype.Component;

@Component
class PipelineServiceStarter implements PipelineStarter {

    private final PipelineService pipelineService;

    PipelineServiceStarter(PipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    @Override
    public UUID start(UUID connectorId) {
        return pipelineService.createExecution(connectorId).executionId();
    }
}
