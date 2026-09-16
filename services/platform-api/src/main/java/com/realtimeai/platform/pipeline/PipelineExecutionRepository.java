package com.realtimeai.platform.pipeline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PipelineExecutionRepository extends JpaRepository<PipelineExecutionEntity, UUID> {

    Optional<PipelineExecutionEntity> findFirstByConnectorIdOrderByCreatedAtDesc(UUID connectorId);
}
