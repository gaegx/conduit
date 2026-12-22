package com.diploma.platform.sandboxruntime.instance;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.diploma.platform.sandboxruntime.docker.SandboxSpec;

public class InstanceRepository {

    private final Map<String, SandboxInstance> instances = new ConcurrentHashMap<>();
    private final InstanceStateStore stateStore;

    public InstanceRepository() {
        this(InstanceStateStore.noop());
    }

    public InstanceRepository(InstanceStateStore stateStore) {
        this.stateStore = stateStore == null ? InstanceStateStore.noop() : stateStore;
    }

    public void save(String instanceId, SandboxSpec spec) {
        upsert(instanceId, spec);
    }

    public void upsert(String instanceId, SandboxSpec spec) {
        instances.put(instanceId, new SandboxInstance(instanceId, spec, Instant.now()));
        stateStore.save(instanceId, spec);
    }

    public Optional<SandboxInstance> findById(String instanceId) {
        return Optional.ofNullable(instances.get(instanceId));
    }

    public Optional<SandboxInstance> findByConnectorId(String connectorId) {
        return findAllByConnectorId(connectorId).stream().findFirst();
    }

    public List<SandboxInstance> findAllByConnectorId(String connectorId) {
        return instances.values().stream()
                .filter(instance -> instance.spec().connectorId().equals(connectorId))
                .toList();
    }

    public void remove(String instanceId) {
        instances.remove(instanceId);
        stateStore.delete(instanceId);
    }

    public Optional<SandboxSpec> loadPersisted(String instanceId) {
        return stateStore.load(instanceId);
    }

    public record SandboxInstance(String instanceId, SandboxSpec spec, Instant createdAt) {
    }
}
