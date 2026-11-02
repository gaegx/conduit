package com.diploma.platform.platformapi.pipeline;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connectors/{connectorId}/pipeline")
class PipelineController {

    private final PipelineService service;

    PipelineController(PipelineService service) {
        this.service = service;
    }

    @PostMapping("/start")
    StartPipelineResponse start(@PathVariable UUID connectorId) {
        return service.createExecution(connectorId);
    }

    @GetMapping
    PipelineExecutionResponse findLatest(@PathVariable UUID connectorId) {
        return service.findLatest(connectorId);
    }

    @PostMapping("/research/answers")
    ResearchAnswerResponse submitResearchAnswers(
            @PathVariable UUID connectorId,
            @RequestBody ResearchAnswersRequest request) {
        return service.submitResearchAnswers(connectorId, request);
    }
}
