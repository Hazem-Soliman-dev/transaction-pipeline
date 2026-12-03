package com.pipeline.exception;

public class GatewayTimeoutException extends PipelineException {
    public GatewayTimeoutException() {
        super(true);
    }

    public GatewayTimeoutException(String message) {
        super(true, message);
    }

    public GatewayTimeoutException(String message, Throwable cause) {
        super(true, message, cause);
    }
}
