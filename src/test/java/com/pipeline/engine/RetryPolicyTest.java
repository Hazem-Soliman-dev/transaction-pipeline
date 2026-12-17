package com.pipeline.engine;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class RetryPolicyTest {

    @Test
    void shouldCreateNoRetryPolicy() {
        RetryPolicy policy = RetryPolicy.none();

        assertEquals(1, policy.maxAttempts());
        assertFalse(policy.hasRetries());
        assertEquals(Duration.ZERO, policy.delayForAttempt(1));
    }

    @Test
    void shouldComputeFixedBackoffDelay() {
        RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(50));

        assertTrue(policy.hasRetries());
        assertEquals(Duration.ofMillis(50), policy.delayForAttempt(1));
        assertEquals(Duration.ofMillis(50), policy.delayForAttempt(2));
    }

    @Test
    void shouldComputeExponentialBackoffAndClampToMaxDelay() {
        RetryPolicy policy = RetryPolicy.exponential(
                5,
                Duration.ofMillis(100),
                2.0,
                Duration.ofMillis(350)
        );

        assertEquals(Duration.ofMillis(100), policy.delayForAttempt(1));
        assertEquals(Duration.ofMillis(200), policy.delayForAttempt(2));
        assertEquals(Duration.ofMillis(350), policy.delayForAttempt(3));
        assertEquals(Duration.ofMillis(350), policy.delayForAttempt(1000));
    }

    @Test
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
    }

    @Test
    void shouldValidateConstructorAndAttemptBounds() {
        assertThrows(NullPointerException.class,
                () -> new RetryPolicy(2, null, 1.0, Duration.ZERO, false));
        assertThrows(NullPointerException.class,
                () -> new RetryPolicy(2, Duration.ZERO, 1.0, null, false));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.fixed(0, Duration.ofMillis(10)));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.fixed(2, Duration.ofMillis(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.exponential(2, Duration.ofMillis(10), 0.5, Duration.ofMillis(20)));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.exponential(2, Duration.ofMillis(10), Double.NaN, Duration.ofMillis(20)));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.exponential(2, Duration.ofMillis(10), Double.POSITIVE_INFINITY, Duration.ofMillis(20)));
        assertThrows(IllegalArgumentException.class,
                () -> RetryPolicy.exponential(2, Duration.ofMillis(50), 2.0, Duration.ofMillis(10)));

        RetryPolicy valid = RetryPolicy.fixed(2, Duration.ofMillis(10));
        assertThrows(IllegalArgumentException.class, () -> valid.delayForAttempt(0));
    }
}
