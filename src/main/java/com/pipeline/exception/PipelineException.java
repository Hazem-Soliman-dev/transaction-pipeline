package com.pipeline.exception;

public abstract class PipelineException extends RuntimeException {
    private final boolean retryable;

    public PipelineException(boolean retryable, String message) {
        super(message);
        this.retryable = retryable;
    }

    public PipelineException(boolean retryable, String message, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public PipelineException(boolean retryable) {
        super();
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}