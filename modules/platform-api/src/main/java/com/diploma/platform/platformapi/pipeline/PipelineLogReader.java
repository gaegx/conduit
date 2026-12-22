package com.diploma.platform.platformapi.pipeline;

import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineLogRepository.PipelineLogRow;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class PipelineLogReader {

    static final int MAX_LOGS = 500;

    private final PipelineExecutionRepository executionRepository;
    private final PipelineLogRepository logRepository;

    PipelineLogReader(PipelineExecutionRepository executionRepository, PipelineLogRepository logRepository) {
        this.executionRepository = executionRepository;
        this.logRepository = logRepository;
    }

    PipelineLogsResponse findLatestLogs(UUID connectorId) {
        PipelineExecutionRow execution = executionRepository.findLatestByConnectorId(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        if (!connectorId.equals(execution.connectorId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found");
        }
        List<PipelineLogResponse> logs = logRepository.findByExecutionId(execution.id(), MAX_LOGS).stream()
                .map(this::toResponse)
                .toList();
        return new PipelineLogsResponse(execution.id(), logs);
    }

    private PipelineLogResponse toResponse(PipelineLogRow row) {
        return new PipelineLogResponse(
                row.id(),
                row.stage(),
                row.level(),
                row.message(),
                row.createdAt(),
                row.payload());
    }
}
