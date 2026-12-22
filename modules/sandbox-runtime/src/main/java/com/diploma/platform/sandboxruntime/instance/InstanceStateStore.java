package com.diploma.platform.sandboxruntime.instance;

import java.util.Optional;

import com.diploma.platform.sandboxruntime.docker.SandboxSpec;

/**
 * Durable copy of a running instance spec. Secrets stay in the encrypted form received on the bus.
 */
public interface InstanceStateStore {

    void save(String instanceId, SandboxSpec spec);

    Optional<SandboxSpec> load(String instanceId);

    void delete(String instanceId);

    static InstanceStateStore noop() {
        return new InstanceStateStore() {
            @Override
            public void save(String instanceId, SandboxSpec spec) {
            }

            @Override
            public Optional<SandboxSpec> load(String instanceId) {
                return Optional.empty();
            }

            @Override
            public void delete(String instanceId) {
            }
        };
    }
}
