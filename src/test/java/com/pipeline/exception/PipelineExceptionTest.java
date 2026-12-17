package com.pipeline.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("PipelineException hierarchy")
class PipelineExceptionTest {

    @Nested
    @DisplayName("GatewayTimeoutException")
    class GatewayTimeoutExceptionTests {

        @Test
        @DisplayName("marks all constructors as retryable and preserves message and cause")
        void shouldPreserveRetryableFlagMessageAndCause() {
            Throwable cause = new IllegalStateException("Socket closed");

            GatewayTimeoutException bare = new GatewayTimeoutException();
            GatewayTimeoutException withMessage = new GatewayTimeoutException("Gateway timed out");
            GatewayTimeoutException withCause = new GatewayTimeoutException("Gateway timed out", cause);

            assertAll(
                    () -> assertTrue(bare.isRetryable()),
                    () -> assertNull(bare.getMessage()),
                    () -> assertNull(bare.getCause()),
                    () -> assertTrue(withMessage.isRetryable()),
                    () -> assertEquals("Gateway timed out", withMessage.getMessage()),
                    () -> assertNull(withMessage.getCause()),
                    () -> assertTrue(withCause.isRetryable()),
                    () -> assertEquals("Gateway timed out", withCause.getMessage()),
                    () -> assertSame(cause, withCause.getCause())
            );
        }
    }

    @Nested
    @DisplayName("InvalidAccountException")
    class InvalidAccountExceptionTests {

        @Test
        @DisplayName("marks all constructors as non-retryable and preserves message and cause")
        void shouldPreserveNonRetryableFlagMessageAndCause() {
            Throwable cause = new IllegalArgumentException("Unknown IBAN");

            InvalidAccountException bare = new InvalidAccountException();
            InvalidAccountException withMessage = new InvalidAccountException("Account closed");
            InvalidAccountException withCause = new InvalidAccountException("Account closed", cause);

            assertAll(
                    () -> assertFalse(bare.isRetryable()),
                    () -> assertNull(bare.getMessage()),
                    () -> assertNull(bare.getCause()),
                    () -> assertFalse(withMessage.isRetryable()),
                    () -> assertEquals("Account closed", withMessage.getMessage()),
                    () -> assertNull(withMessage.getCause()),
                    () -> assertFalse(withCause.isRetryable()),
                    () -> assertEquals("Account closed", withCause.getMessage()),
                    () -> assertSame(cause, withCause.getCause())
            );
        }
    }

    @Test
    @DisplayName("supports custom PipelineException subclasses with configurable retryability")
    void shouldSupportCustomSubclasses() {
        PipelineException retryable = new PipelineException(true, "Transient") {};
        PipelineException fatal = new PipelineException(false, "Fatal", new RuntimeException("root")) {};

        assertAll(
                () -> assertTrue(retryable.isRetryable()),
                () -> assertEquals("Transient", retryable.getMessage()),
                () -> assertFalse(fatal.isRetryable()),
                () -> assertEquals("Fatal", fatal.getMessage()),
                () -> assertNotNull(fatal.getCause())
        );
    }
}
