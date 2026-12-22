package com.diploma.platform.platformapi.pipeline;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
public class PipelineSseHub {

    private static final long TIMEOUT_MS = 30 * 60 * 1000L;

    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    private final PipelineLogWriter pipelineLogWriter;

    PipelineSseHub(ObjectMapper objectMapper, PipelineLogWriter pipelineLogWriter) {
        this.objectMapper = objectMapper;
        this.pipelineLogWriter = pipelineLogWriter;
    }

    public void emit(UUID executionId, String eventName, Object data) {
        try {
            pipelineLogWriter.persist(executionId, eventName, data);
        } catch (RuntimeException ignored) {
            // Persistence must not interrupt the live SSE stream.
        }

        List<SseEmitter> executionEmitters = emitters.get(executionId);
        if (executionEmitters == null || executionEmitters.isEmpty()) {
            return;
        }

        String json = toJson(data);
        for (SseEmitter emitter : executionEmitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(json));
            } catch (IOException | IllegalStateException e) {
                remove(executionId, emitter);
            }
        }
    }

    public SseEmitter subscribe(UUID executionId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.computeIfAbsent(executionId, ignored -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(executionId, emitter));
        emitter.onTimeout(() -> remove(executionId, emitter));
        emitter.onError(ignored -> remove(executionId, emitter));
        return emitter;
    }

    private void remove(UUID executionId, SseEmitter emitter) {
        List<SseEmitter> executionEmitters = emitters.get(executionId);
        if (executionEmitters == null) {
            return;
        }
        executionEmitters.remove(emitter);
        if (executionEmitters.isEmpty()) {
            emitters.remove(executionId, executionEmitters);
        }
    }

    private String toJson(Object data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize SSE payload", e);
        }
    }
}
