package com.pipeline.stage;

import com.pipeline.engine.RetryPolicy;
import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.exception.InvalidAccountException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RetryingStageTest {

    private Transaction sampleTx() {
        return new Transaction("TX-1", "ACC-1", new BigDecimal("100.00"), "USD", Instant.now());
    }

    private StageChain approveNext() {
        return tx -> new ProcessingResult.Approved(tx, tx.amount());
    }

    @Test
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
    void shouldRetryReturnedRetryableFailedResult() {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    if (calls.incrementAndGet() == 1) {
                        return new ProcessingResult.Failed(tx.id(), new GatewayTimeoutException("Timeout"), true);
                    }
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(2, Duration.ofMillis(25)),
                sleeps::add
        );

        ProcessingResult result = stage.process(sampleTx(), approveNext());

        assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(2, calls.get());
        assertEquals(List.of(Duration.ofMillis(25)), sleeps);
    }

    @Test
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
    void shouldNotRetryNonRetryableFailuresOrRejections() {
        AtomicInteger nonRetryableCalls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage invalidAccountStage = new RetryingStage(
                (tx, next) -> {
                    nonRetryableCalls.incrementAndGet();
                    throw new InvalidAccountException("Closed");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        assertThrows(InvalidAccountException.class, () -> invalidAccountStage.process(sampleTx(), approveNext()));
        assertEquals(1, nonRetryableCalls.get());
        assertTrue(sleeps.isEmpty());

        AtomicInteger rejectedCalls = new AtomicInteger();
        RetryingStage rejectingStage = new RetryingStage(
                (tx, next) -> {
                    rejectedCalls.incrementAndGet();
                    return new ProcessingResult.Rejected(tx.id(), "Policy violation");
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );
        ProcessingResult rejected = rejectingStage.process(sampleTx(), approveNext());
        assertInstanceOf(ProcessingResult.Rejected.class, rejected);
        assertEquals(1, rejectedCalls.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void shouldNotRetryWhenDownstreamStageFails() {
        AtomicInteger upstreamCalls = new AtomicInteger();
        List<Duration> sleeps = new ArrayList<>();

        RetryingStage upstreamStage = new RetryingStage(
                (tx, next) -> {
                    upstreamCalls.incrementAndGet();
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(3, Duration.ofMillis(10)),
                sleeps::add
        );

        assertThrows(GatewayTimeoutException.class, () -> upstreamStage.process(sampleTx(), tx -> {
            throw new GatewayTimeoutException("Downstream exhausted");
        }));
        assertEquals(1, upstreamCalls.get(), "Upstream stage must not re-run when downstream throws");
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void shouldRestoreInterruptFlagAndStopRetryingWhenInterruptedDuringBackoff() {
        AtomicInteger calls = new AtomicInteger();

        RetryingStage stage = new RetryingStage(
                (tx, next) -> {
                    calls.incrementAndGet();
                    throw new GatewayTimeoutException("Timeout");
                },
                RetryPolicy.fixed(5, Duration.ofMillis(50)),
                delay -> {
                    throw new InterruptedException("Test interrupt");
                }
        );

        try {
            assertThrows(GatewayTimeoutException.class, () -> stage.process(sampleTx(), approveNext()));
            assertEquals(1, calls.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
