package com.pipeline.engine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("RetryPolicy")
class RetryPolicyTest {

    @Test
    @DisplayName("creates no-retry policy with zero delay")
    void shouldCreateNoRetryPolicy() {
        RetryPolicy policy = RetryPolicy.none();

        assertEquals(1, policy.maxAttempts());
        assertFalse(policy.hasRetries());
        assertEquals(Duration.ZERO, policy.delayForAttempt(1));
    }

    @Test
    @DisplayName("treats maxAttempts == 1 or initialDelay == 0 as zero backoff delay")
    void shouldReturnZeroDelayForSingleAttemptOrZeroInitialDelay() {
        RetryPolicy singleAttempt = RetryPolicy.fixed(1, Duration.ofMillis(200));
        RetryPolicy zeroInitialWithJitter = RetryPolicy.exponentialWithJitter(
                4, Duration.ZERO, 2.0, Duration.ofSeconds(1)
        );

        assertAll(
                () -> assertFalse(singleAttempt.hasRetries()),
                () -> assertEquals(Duration.ZERO, singleAttempt.delayForAttempt(1)),
                () -> assertTrue(zeroInitialWithJitter.hasRetries()),
                () -> assertEquals(Duration.ZERO, zeroInitialWithJitter.delayForAttempt(1)),
                () -> assertEquals(Duration.ZERO, zeroInitialWithJitter.delayForAttempt(3))
        );
    }

    @Test
    @DisplayName("computes fixed backoff delay")
    void shouldComputeFixedBackoffDelay() {
        RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(50));

        assertTrue(policy.hasRetries());
        assertEquals(Duration.ofMillis(50), policy.delayForAttempt(1));
        assertEquals(Duration.ofMillis(50), policy.delayForAttempt(2));
    }

    @Test
    @DisplayName("computes exponential backoff with seconds+nanos precision and clamps to maxDelay")
    void shouldComputeExponentialBackoffAndClampToMaxDelay() {
        RetryPolicy policy = RetryPolicy.exponential(
                5,
                Duration.ofSeconds(1, 500_000_000),
                2.0,
                Duration.ofSeconds(4)
        );

        assertAll(
                () -> assertEquals(Duration.ofSeconds(1, 500_000_000), policy.delayForAttempt(1)),
                () -> assertEquals(Duration.ofSeconds(3), policy.delayForAttempt(2)),
                () -> assertEquals(Duration.ofSeconds(4), policy.delayForAttempt(3)),
                () -> assertEquals(Duration.ofSeconds(4), policy.delayForAttempt(1000))
        );
    }

    @Test
    @DisplayName("accepts boundary multiplier 1.0 and equal initial/max delay")
    void shouldAcceptBoundaryMultiplierAndEqualDelays() {
        RetryPolicy policy = RetryPolicy.exponential(3, Duration.ofMillis(25), 1.0, Duration.ofMillis(25));

        assertEquals(Duration.ofMillis(25), policy.delayForAttempt(1));
        assertEquals(Duration.ofMillis(25), policy.delayForAttempt(2));
    }

    @Test
    @DisplayName("applies equal jitter within [delay / 2, delay]")
    void shouldApplyEqualJitterWithinExpectedRange() {
        RetryPolicy policy = RetryPolicy.exponentialWithJitter(
                4,
                Duration.ofMillis(100),
                2.0,
                Duration.ofMillis(500)
        );

        for (int i = 0; i < 50; i++) {
            Duration delay = policy.delayForAttempt(2); // base 200ms -> [100ms, 200ms]
            assertTrue(delay.compareTo(Duration.ofMillis(100)) >= 0, "Delay below lower jitter bound: " + delay);
            assertTrue(delay.compareTo(Duration.ofMillis(200)) <= 0, "Delay above upper jitter bound: " + delay);
        }

        RetryPolicy oneNanoJitter = RetryPolicy.exponentialWithJitter(
                2, Duration.ofNanos(1), 1.0, Duration.ofNanos(1)
        );
        Duration nanoDelay = oneNanoJitter.delayForAttempt(1);
        assertTrue(nanoDelay.compareTo(Duration.ZERO) >= 0 && nanoDelay.compareTo(Duration.ofNanos(1)) <= 0);
    }

    @Test
    @DisplayName("clamps overflowed backoff calculations safely to Long.MAX_VALUE nanos")
    void shouldClampHugeDelaysSafely() {
        RetryPolicy policy = RetryPolicy.exponential(
                5, Duration.ofDays(365), 10.0, Duration.ofNanos(Long.MAX_VALUE)
        );

        Duration delay = policy.delayForAttempt(50);
        assertEquals(Duration.ofNanos(Long.MAX_VALUE), delay);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -100})
    @DisplayName("rejects non-positive failedAttempt values")
    void shouldRejectNonPositiveAttemptNumber(int attempt) {
        RetryPolicy valid = RetryPolicy.fixed(2, Duration.ofMillis(10));
        assertThrows(IllegalArgumentException.class, () -> valid.delayForAttempt(attempt));
    }

    @Test
    @DisplayName("validates constructor bounds")
    void shouldValidateConstructorBounds() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> new RetryPolicy(2, null, 1.0, Duration.ZERO, false)),
                () -> assertThrows(NullPointerException.class,
                        () -> new RetryPolicy(2, Duration.ZERO, 1.0, null, false)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.fixed(0, Duration.ofMillis(10))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.fixed(2, Duration.ofMillis(-1))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.exponential(2, Duration.ofMillis(10), 0.5, Duration.ofMillis(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.exponential(2, Duration.ofMillis(10), Double.NaN, Duration.ofMillis(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.exponential(2, Duration.ofMillis(10), Double.POSITIVE_INFINITY, Duration.ofMillis(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.exponential(2, Duration.ofMillis(10), Double.NEGATIVE_INFINITY, Duration.ofMillis(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> RetryPolicy.exponential(2, Duration.ofMillis(50), 2.0, Duration.ofMillis(10)))
        );
    }
}
