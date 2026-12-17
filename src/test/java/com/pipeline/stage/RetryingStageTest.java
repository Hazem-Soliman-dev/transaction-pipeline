package com.pipeline.stage;

import com.pipeline.engine.RetryPolicy;
import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.exception.InvalidAccountException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("RetryingStage")
class RetryingStageTest {

    private Transaction sampleTx() {
        return new Transaction("TX-1", "ACC-1", new BigDecimal("100.00"), "USD", Instant.now());
    }

    private StageChain approveNext() {
        return tx -> new ProcessingResult.Approved(tx, tx.amount());
    }

    @Test
    @DisplayName("succeeds without sleeping when first attempt passes")
    void shouldSucceedWithoutSleepingWhenFirstAttemptPasses() {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    calls.incrementAndGet();
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(50)),
                sleeps::add
        );

        ProcessingResult result = stage.process(sampleTx(), approveNext());

        assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(1, calls.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    @DisplayName("delegates directly without retrying when policy is RetryPolicy.none()")
    void shouldDelegateDirectlyWhenRetryPolicyHasNoRetries() {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage throwingStage = new RetryingStage(
                (tx, next) -> {
                    calls.incrementAndGet();
                    throw new GatewayTimeoutException("Timeout");
                },
                RetryPolicy.none(),
                sleeps::add
        );

        assertThrows(GatewayTimeoutException.class, () -> throwingStage.process(sampleTx(), approveNext()));
        assertEquals(1, calls.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    @DisplayName("retries transient exception with exponential backoff and succeeds")
    void shouldRetryTransientExceptionWithExponentialBackoffAndSucceed() {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();
        RetryPolicy policy = RetryPolicy.exponential(3, Duration.ofMillis(100), 2.0, Duration.ofMillis(500));

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    if (calls.incrementAndGet() < 3) {
                        throw new GatewayTimeoutException("Temporary timeout");
                    }
                    return next.proceed(tx);
                },
                policy,
                sleeps::add
        );

        ProcessingResult result = stage.process(sampleTx(), approveNext());

        assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(3, calls.get());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200)), sleeps);
    }

    @Test
    @DisplayName("skips invoking sleeper when backoff delay is Duration.ZERO")
    void shouldSkipSleeperWhenBackoffDelayIsZero() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger sleeperCalls = new AtomicInteger();

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    if (calls.incrementAndGet() < 3) {
                        throw new GatewayTimeoutException("Temporary timeout");
                    }
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(3, Duration.ZERO),
                delay -> sleeperCalls.incrementAndGet()
        );

        ProcessingResult result = stage.process(sampleTx(), approveNext());

        assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(3, calls.get());
        assertEquals(0, sleeperCalls.get());
    }

    @Test
    @DisplayName("retries returned retryable Failed result until success or attempt exhaustion")
    void shouldRetryReturnedRetryableFailedResult() {
        AtomicInteger recoverCalls = new AtomicInteger();
        List<Duration> recoverSleeps = new ArrayList<>();

        RetryingStage recoveringStage = new RetryingStage(
                (tx, next) -> {
                    if (recoverCalls.incrementAndGet() == 1) {
                        return new ProcessingResult.Failed(tx.id(), new GatewayTimeoutException("Timeout"), true);
                    }
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(2, Duration.ofMillis(25)),
                recoverSleeps::add
        );

        ProcessingResult recovered = recoveringStage.process(sampleTx(), approveNext());
        assertInstanceOf(ProcessingResult.Approved.class, recovered);
        assertEquals(2, recoverCalls.get());
        assertEquals(List.of(Duration.ofMillis(25)), recoverSleeps);

        AtomicInteger exhaustedCalls = new AtomicInteger();
        List<Duration> exhaustedSleeps = new ArrayList<>();
        RetryingStage exhaustedStage = new RetryingStage(
                (tx, next) -> {
                    exhaustedCalls.incrementAndGet();
                    return new ProcessingResult.Failed(tx.id(), new GatewayTimeoutException("Still down"), true);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                exhaustedSleeps::add
        );

        ProcessingResult exhausted = exhaustedStage.process(sampleTx(), approveNext());
        ProcessingResult.Failed failed = assertInstanceOf(ProcessingResult.Failed.class, exhausted);
        assertTrue(failed.retryable());
        assertEquals(3, exhaustedCalls.get());
        assertEquals(2, exhaustedSleeps.size());
    }

    @Test
    @DisplayName("throws retryable exception after exhausting attempts")
    void shouldThrowRetryableExceptionAfterExhaustingAttempts() {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    calls.incrementAndGet();
                    throw new GatewayTimeoutException("Still down");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );

        assertThrows(GatewayTimeoutException.class, () -> stage.process(sampleTx(), approveNext()));
        assertEquals(3, calls.get());
        assertEquals(2, sleeps.size());
    }

    @Test
    @DisplayName("does not retry non-retryable exceptions, unchecked exceptions, non-retryable Failed results, or rejections")
    void shouldNotRetryNonRetryableFailuresOrRejections() {
        List<Duration> sleeps = new ArrayList<>();

        AtomicInteger invalidAccountCalls = new AtomicInteger();
        RetryingStage invalidAccountStage = new RetryingStage(
                (tx, next) -> {
                    invalidAccountCalls.incrementAndGet();
                    throw new InvalidAccountException("Closed");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        assertThrows(InvalidAccountException.class, () -> invalidAccountStage.process(sampleTx(), approveNext()));

        AtomicInteger runtimeCalls = new AtomicInteger();
        RetryingStage runtimeStage = new RetryingStage(
                (tx, next) -> {
                    runtimeCalls.incrementAndGet();
                    throw new IllegalStateException("Bug");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        assertThrows(IllegalStateException.class, () -> runtimeStage.process(sampleTx(), approveNext()));

        AtomicInteger nonRetryableFailedCalls = new AtomicInteger();
        RetryingStage nonRetryableFailedStage = new RetryingStage(
                (tx, next) -> {
                    nonRetryableFailedCalls.incrementAndGet();
                    return new ProcessingResult.Failed(tx.id(), new InvalidAccountException("Closed"), false);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        assertInstanceOf(ProcessingResult.Failed.class, nonRetryableFailedStage.process(sampleTx(), approveNext()));

        AtomicInteger rejectedCalls = new AtomicInteger();
        RetryingStage rejectingStage = new RetryingStage(
                (tx, next) -> {
                    rejectedCalls.incrementAndGet();
                    return new ProcessingResult.Rejected(tx.id(), "Policy violation");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        assertInstanceOf(ProcessingResult.Rejected.class, rejectingStage.process(sampleTx(), approveNext()));

        assertAll(
                () -> assertEquals(1, invalidAccountCalls.get()),
                () -> assertEquals(1, runtimeCalls.get()),
                () -> assertEquals(1, nonRetryableFailedCalls.get()),
                () -> assertEquals(1, rejectedCalls.get()),
                () -> assertTrue(sleeps.isEmpty())
        );
    }

    @Test
    @DisplayName("does not retry when downstream stage throws or returns retryable Failed result")
    void shouldNotRetryWhenDownstreamStageFails() {
        AtomicInteger upstreamThrowCalls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage upstreamThrowing = new RetryingStage(
                (tx, next) -> {
                    upstreamThrowCalls.incrementAndGet();
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );

        assertThrows(GatewayTimeoutException.class, () -> upstreamThrowing.process(sampleTx(), tx -> {
            throw new GatewayTimeoutException("Downstream exhausted");
        }));

        AtomicInteger upstreamResultCalls = new AtomicInteger();
        RetryingStage upstreamReturning = new RetryingStage(
                (tx, next) -> {
                    upstreamResultCalls.incrementAndGet();
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );

        ProcessingResult downstreamFailedResult = upstreamReturning.process(
                sampleTx(),
                tx -> new ProcessingResult.Failed(tx.id(), new GatewayTimeoutException("Downstream failed"), true)
        );

        assertAll(
                () -> assertEquals(1, upstreamThrowCalls.get(), "Upstream must not re-run when downstream throws"),
                () -> assertEquals(1, upstreamResultCalls.get(), "Upstream must not re-run when downstream returns retryable Failed"),
                () -> assertInstanceOf(ProcessingResult.Failed.class, downstreamFailedResult),
                () -> assertTrue(sleeps.isEmpty())
        );
    }

    @Test
    @DisplayName("restores interrupt flag and stops retrying when interrupted during backoff")
    void shouldRestoreInterruptFlagAndStopRetryingWhenInterruptedDuringBackoff() {
        AtomicInteger throwingCalls = new AtomicInteger();
        RetryingStage throwingStage = new RetryingStage(
                (tx, next) -> {
                    throwingCalls.incrementAndGet();
                    throw new GatewayTimeoutException("Timeout");
                },
                RetryPolicy.fixed(5, Duration.ofMillis(50)),
                delay -> {
                    throw new InterruptedException("Test interrupt");
                }
        );

        try {
            assertThrows(GatewayTimeoutException.class, () -> throwingStage.process(sampleTx(), approveNext()));
            assertEquals(1, throwingCalls.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        AtomicInteger returningCalls = new AtomicInteger();
        RetryingStage returningStage = new RetryingStage(
                (tx, next) -> {
                    returningCalls.incrementAndGet();
                    return new ProcessingResult.Failed(tx.id(), new GatewayTimeoutException("Timeout"), true);
                },
                RetryPolicy.fixed(5, Duration.ofMillis(50)),
                delay -> {
                    throw new InterruptedException("Test interrupt");
                }
        );

        try {
            ProcessingResult result = returningStage.process(sampleTx(), approveNext());
            assertInstanceOf(ProcessingResult.Failed.class, result);
            assertEquals(1, returningCalls.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("validates constructor arguments and process parameters")
    void shouldRejectNullArguments() {
        PipelineStage noop = (tx, next) -> next.proceed(tx);
        RetryingStage stage = new RetryingStage(noop, RetryPolicy.none());

        assertAll(
                () -> assertThrows(NullPointerException.class, () -> new RetryingStage(null, RetryPolicy.none())),
                () -> assertThrows(NullPointerException.class, () -> new RetryingStage(noop, null)),
                () -> assertThrows(NullPointerException.class, () -> new RetryingStage(noop, RetryPolicy.none(), null)),
                () -> assertThrows(NullPointerException.class, () -> stage.process(null, approveNext())),
                () -> assertThrows(NullPointerException.class, () -> stage.process(sampleTx(), null))
        );
    }
}
