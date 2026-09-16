package com.diploma.platform.sandboxruntime.docker;

public interface SandboxExecutor {

    String start(SandboxSpec spec);

    void stop(String instanceId);
}
