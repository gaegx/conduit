package com.diploma.platform.platformapi.pipeline;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PipelineSseHubTest {

    @Mock
    private PipelineLogWriter pipelineLogWriter;

    @Test
    void emitPersistsEvenWhenNoSseSubscribers() {
        PipelineSseHub hub = new PipelineSseHub(new ObjectMapper(), pipelineLogWriter);
        UUID executionId = UUID.randomUUID();
        PipelineLogEvent event = new PipelineLogEvent("SANDBOX", "running");

        hub.emit(executionId, "log.append", event);

        verify(pipelineLogWriter).persist(executionId, "log.append", event);
    }

    @Test
    void emitStillPushesWhenPersistFails() {
        PipelineSseHub hub = new PipelineSseHub(new ObjectMapper(), pipelineLogWriter);
        UUID executionId = UUID.randomUUID();
        PipelineStageResponse event = new PipelineStageResponse("BUILD", "SUCCESS");
        doThrow(new RuntimeException("db unavailable")).when(pipelineLogWriter)
                .persist(executionId, "stage.updated", event);

        hub.emit(executionId, "stage.updated", event);

        verify(pipelineLogWriter).persist(executionId, "stage.updated", event);
    }
}
