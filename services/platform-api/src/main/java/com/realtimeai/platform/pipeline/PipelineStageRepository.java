package com.realtimeai.platform.pipeline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PipelineStageRepository extends JpaRepository<PipelineStageEntity, UUID> {

    List<PipelineStageEntity> findByExecutionIdOrderByNameAsc(UUID executionId);

    java.util.Optional<PipelineStageEntity> findByExecutionIdAndName(UUID executionId, String name);
}
