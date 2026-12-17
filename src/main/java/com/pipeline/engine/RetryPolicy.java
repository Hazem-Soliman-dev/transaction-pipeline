package com.pipeline.engine;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Immutable configuration for retrying transient ({@code retryable}) pipeline failures.
 *
 * <p>When {@code jitter} is enabled, equal jitter in {@code [delay / 2, delay]} is applied
 * to spread concurrent retry bursts while preserving progressive backoff.</p>
 */
public record RetryPolicy(
        int maxAttempts,
        Duration initialDelay,
        double backoffMultiplier,
        Duration maxDelay,
        boolean jitter
) {

    public RetryPolicy {
        Objects.requireNonNull(initialDelay, "Initial delay must not be null");
        Objects.requireNonNull(maxDelay, "Max delay must not be null");

        if (maxAttempts < 1) {
            throw new IllegalArgumentException("Max attempts must be at least 1");
        }
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException("Initial delay must not be negative");
        }
        if (Double.isNaN(backoffMultiplier) || Double.isInfinite(backoffMultiplier) || backoffMultiplier < 1.0) {
            throw new IllegalArgumentException("Backoff multiplier must be a finite number >= 1.0");
        }
        if (maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("Max delay must not be less than initial delay");
        }
    }

    public static RetryPolicy none() {
        return new RetryPolicy(1, Duration.ZERO, 1.0, Duration.ZERO, false);
    }

    public static RetryPolicy fixed(int maxAttempts, Duration delay) {
        return new RetryPolicy(maxAttempts, delay, 1.0, delay, false);
    }

    public static RetryPolicy exponential(
            int maxAttempts,
            Duration initialDelay,
            double backoffMultiplier,
            Duration maxDelay
    ) {
        return new RetryPolicy(maxAttempts, initialDelay, backoffMultiplier, maxDelay, false);
    }

    public static RetryPolicy exponentialWithJitter(
            int maxAttempts,
            Duration initialDelay,
            double backoffMultiplier,
            Duration maxDelay
    ) {
        return new RetryPolicy(maxAttempts, initialDelay, backoffMultiplier, maxDelay, true);
    }

    public boolean hasRetries() {
        return maxAttempts > 1;
    }

    /**
     * Calculates the backoff delay after the given 1-based failed attempt.
     *
     * @param failedAttempt the 1-based attempt number that just failed ({@code >= 1})
     * @return the delay to wait before the next attempt
     */
    public Duration delayForAttempt(int failedAttempt) {
        if (failedAttempt < 1) {
            throw new IllegalArgumentException("Failed attempt must be at least 1");
        }
        if (initialDelay.isZero() || maxAttempts <= 1) {
            return Duration.ZERO;
        }

        double factor = Math.pow(backoffMultiplier, failedAttempt - 1);
        double initialNanos = toNanosDouble(initialDelay);
        double maxNanos = toNanosDouble(maxDelay);
        double boundedNanos = Math.min(initialNanos * factor, maxNanos);

        if (jitter && boundedNanos >= 1.0) {
            double factorJitter = 0.5 + 0.5 * ThreadLocalRandom.current().nextDouble();
            boundedNanos = boundedNanos * factorJitter;
        }

        long clampedNanos = boundedNanos >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) boundedNanos;
        return Duration.ofNanos(clampedNanos);
    }

    private static double toNanosDouble(Duration duration) {
        return (double) duration.getSeconds() * 1_000_000_000.0 + duration.getNano();
    }
}
