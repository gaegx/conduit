package com.diploma.platform.platformapi.pipeline;

public class StageExecutionException extends RuntimeException {

    private final String stage;

    public StageExecutionException(String stage, String message) {
        super(message);
        this.stage = stage;
    }

    public StageExecutionException(String stage, String message, Throwable cause) {
        super(message, cause);
        this.stage = stage;
    }

    public String stage() {
        return stage;
    }
}
