package com.diploma.platform.platformapi.pipeline;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import com.diploma.platform.platformapi.connector.ConnectorAccess;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connectors/{connectorId}/pipeline")
class PipelineController {

    private final PipelineService service;
    private final PipelineLogReader logReader;
    private final ConnectorAccess access;

    PipelineController(PipelineService service, PipelineLogReader logReader, ConnectorAccess access) {
        this.service = service;
        this.logReader = logReader;
        this.access = access;
    }

    @PostMapping("/start")
    StartPipelineResponse start(@PathVariable UUID connectorId) {
        access.requireOwned(connectorId);
        return service.createExecution(connectorId);
    }

    @GetMapping
    PipelineExecutionResponse findLatest(@PathVariable UUID connectorId) {
        access.requireOwned(connectorId);
        return service.findLatest(connectorId);
    }

    @GetMapping("/logs")
    PipelineLogsResponse logs(@PathVariable UUID connectorId) {
        access.requireOwned(connectorId);
        return logReader.findLatestLogs(connectorId);
    }

    @PostMapping("/research/answers")
    ResearchAnswerResponse submitResearchAnswers(
            @PathVariable UUID connectorId,
            @RequestBody ResearchAnswersRequest request) {
        access.requireOwned(connectorId);
        return service.submitResearchAnswers(connectorId, request);
    }
}
