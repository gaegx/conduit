package com.realtimeai.common.messaging;

public final class CommandTypes {

    public static final String SANDBOX_START = "sandbox.start";
    public static final String TESTS_RUN = "tests.run";
    public static final String DEPLOY = "deploy";
    public static final String STOP = "stop";
    public static final String ROLLBACK = "rollback";

    private CommandTypes() {
    }
}
