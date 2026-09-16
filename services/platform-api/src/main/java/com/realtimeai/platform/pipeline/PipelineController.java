package com.realtimeai.platform.pipeline;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api")
public class PipelineController {

    private final PipelineService pipelineService;
    private final PipelineSseHub sseHub;

    public PipelineController(PipelineService pipelineService, PipelineSseHub sseHub) {
        this.pipelineService = pipelineService;
        this.sseHub = sseHub;
    }

    @PostMapping("/connectors/{connectorId}/pipeline/start")
    public PipelineView start(@PathVariable UUID connectorId) {
        return pipelineService.start(connectorId);
    }

    @GetMapping("/connectors/{connectorId}/pipeline")
    public PipelineView get(@PathVariable UUID connectorId) {
        return pipelineService.getByConnector(connectorId);
    }

    @GetMapping(path = "/executions/{executionId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable UUID executionId) {
        return sseHub.subscribe(executionId);
    }
}
