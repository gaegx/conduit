package com.diploma.platform.platformapi.pipeline;

import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/executions/{executionId}/stream")
class PipelineSseController {

    private final PipelineSseHub sseHub;
    private final com.diploma.platform.platformapi.connector.ConnectorAccess access;

    PipelineSseController(PipelineSseHub sseHub, com.diploma.platform.platformapi.connector.ConnectorAccess access) {
        this.sseHub = sseHub;
        this.access = access;
    }

    @GetMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter subscribe(@PathVariable UUID executionId) {
        access.requireOwnedExecution(executionId);
        return sseHub.subscribe(executionId);
    }
}
