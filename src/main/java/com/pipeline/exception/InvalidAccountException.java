package com.pipeline.exception;

public class InvalidAccountException extends PipelineException {
    public InvalidAccountException() {
        super(false);
    }

    public InvalidAccountException(String message) {
        super(false, message);
    }

    public InvalidAccountException(String message, Throwable cause) {
        super(false, message, cause);
    }
}
