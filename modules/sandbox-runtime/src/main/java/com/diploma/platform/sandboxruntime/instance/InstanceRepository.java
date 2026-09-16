package com.diploma.platform.sandboxruntime.instance;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.diploma.platform.sandboxruntime.docker.SandboxSpec;

public class InstanceRepository {

    private final Map<String, SandboxInstance> instances = new ConcurrentHashMap<>();

    public void save(String instanceId, SandboxSpec spec) {
        instances.put(instanceId, new SandboxInstance(instanceId, spec, Instant.now()));
    }

    public Optional<SandboxInstance> findById(String instanceId) {
        return Optional.ofNullable(instances.get(instanceId));
    }

    public Optional<SandboxInstance> findByConnectorId(String connectorId) {
        return instances.values().stream()
                .filter(instance -> instance.spec().connectorId().equals(connectorId))
                .findFirst();
    }

    public void remove(String instanceId) {
        instances.remove(instanceId);
    }

    public record SandboxInstance(String instanceId, SandboxSpec spec, Instant createdAt) {
    }
}
