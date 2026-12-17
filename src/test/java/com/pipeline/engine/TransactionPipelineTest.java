package com.pipeline.engine;

import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.exception.InvalidAccountException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.DailyLimitRule;
import com.pipeline.stage.DiscountStage;
import com.pipeline.stage.ExecutionStage;
import com.pipeline.stage.FraudCheckStage;
import com.pipeline.stage.PipelineStage;
import com.pipeline.stage.RetryingStage;
import com.pipeline.stage.ValidationStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("TransactionPipeline")
class TransactionPipelineTest {

    private Transaction sampleTx(String id, String amount) {
        return new Transaction(id, "ACC-1", new BigDecimal(amount), "USD", Instant.now());
    }

    @Test
    @DisplayName("approves transaction with original amount when pipeline has no stages")
    void shouldApproveWhenEmptyPipeline() {
        TransactionPipeline pipeline = TransactionPipeline.builder().build();
        Transaction tx = sampleTx("TX-EMPTY", "123.45");

        ProcessingResult result = pipeline.execute(tx);

        ProcessingResult.Approved approved = assertInstanceOf(ProcessingResult.Approved.class, result);
        assertSame(tx, approved.transaction());
        assertEquals(new BigDecimal("123.45"), approved.finalAmount());
    }

    @Test
    @DisplayName("executes stages in registration order and propagates transformed transactions")
    void shouldExecuteStagesInOrderAndPropagateTransformedTransaction() {
        List<String> trace = new ArrayList<>();
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    trace.add("stage-1:" + tx.amount());
                    return next.proceed(tx);
                })
                .addStage(new DiscountStage(new BigDecimal("0.10")))
                .addStage((tx, next) -> {
                    trace.add("stage-3:" + tx.amount());
                    return next.proceed(tx);
                })
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-1", "100.00"));

        ProcessingResult.Approved approved = assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(new BigDecimal("90.00"), approved.finalAmount());
        assertEquals(List.of("stage-1:100.00", "stage-3:90.00"), trace);
    }

    @Test
    @DisplayName("short-circuits downstream stages when an upstream stage rejects")
    void shouldShortCircuitWhenStageRejects() {
        AtomicBoolean secondStageCalled = new AtomicBoolean(false);

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> new ProcessingResult.Rejected(tx.id(), "Invalid"))
                .addStage((tx, next) -> {
                    secondStageCalled.set(true);
                    return next.proceed(tx);
                })
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-2", "-10.00"));

        assertInstanceOf(ProcessingResult.Rejected.class, result);
        assertFalse(secondStageCalled.get(), "Second stage should not run after rejection");
    }

    @Test
    @DisplayName("maps retryable, non-retryable, and unexpected exceptions to Failed results")
    void shouldMapExceptionsToFailedResults() {
        TransactionPipeline retryablePipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    throw new GatewayTimeoutException("Timeout");
                })
                .build();
        TransactionPipeline nonRetryablePipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    throw new InvalidAccountException("Closed");
                })
                .build();
        TransactionPipeline unexpectedPipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    throw new IllegalStateException("Unexpected");
                })
                .build();

        ProcessingResult.Failed retryable = assertInstanceOf(
                ProcessingResult.Failed.class, retryablePipeline.execute(sampleTx("TX-1", "50.00")));
        ProcessingResult.Failed nonRetryable = assertInstanceOf(
                ProcessingResult.Failed.class, nonRetryablePipeline.execute(sampleTx("TX-2", "50.00")));
        ProcessingResult.Failed unexpected = assertInstanceOf(
                ProcessingResult.Failed.class, unexpectedPipeline.execute(sampleTx("TX-3", "50.00")));

        assertAll(
                () -> assertTrue(retryable.retryable()),
                () -> assertInstanceOf(GatewayTimeoutException.class, retryable.error()),
                () -> assertFalse(nonRetryable.retryable()),
                () -> assertInstanceOf(InvalidAccountException.class, nonRetryable.error()),
                () -> assertFalse(unexpected.retryable()),
                () -> assertInstanceOf(IllegalStateException.class, unexpected.error())
        );
    }

    @Test
    @DisplayName("notifies all listeners across outcomes and isolates failing listeners")
    void shouldNotifyAllListenersAndIsolateBrokenListeners() {
        List<ProcessingResult> secondListenerEvents = new ArrayList<>();

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    if ("TX-REJECT".equals(tx.id())) {
                        return new ProcessingResult.Rejected(tx.id(), "Bad");
                    }
                    if ("TX-FAIL".equals(tx.id())) {
                        throw new InvalidAccountException("Closed");
                    }
                    return next.proceed(tx);
                })
                .addListener(res -> {
                    throw new RuntimeException("Audit DB down");
                })
                .addListener(secondListenerEvents::add)
                .build();

        ProcessingResult approved = pipeline.execute(sampleTx("TX-OK", "75.00"));
        ProcessingResult rejected = pipeline.execute(sampleTx("TX-REJECT", "75.00"));
        ProcessingResult failed = pipeline.execute(sampleTx("TX-FAIL", "75.00"));

        assertAll(
                () -> assertInstanceOf(ProcessingResult.Approved.class, approved),
                () -> assertInstanceOf(ProcessingResult.Rejected.class, rejected),
                () -> assertInstanceOf(ProcessingResult.Failed.class, failed),
                () -> assertEquals(List.of(approved, rejected, failed), secondListenerEvents)
        );
    }

    @Test
    @DisplayName("processes empty and non-empty batches on virtual threads while preserving input order")
    void shouldProcessBatchConcurrentlyOnVirtualThreadsAndPreserveOrder() {
        AtomicBoolean ranOnVirtualThread = new AtomicBoolean(false);
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    if (Thread.currentThread().isVirtual()) {
                        ranOnVirtualThread.set(true);
                    }
                    if ("TX-SLOW".equals(tx.id())) {
                        try {
                            Thread.sleep(25);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return next.proceed(tx);
                })
                .build();

        assertTrue(pipeline.executeBatch(List.of()).isEmpty());

        List<Transaction> batch = List.of(
                sampleTx("TX-SLOW", "10.00"),
                sampleTx("TX-FAST-1", "20.00"),
                sampleTx("TX-FAST-2", "30.00")
        );

        List<ProcessingResult> results = pipeline.executeBatch(batch);

        assertTrue(ranOnVirtualThread.get());
        assertEquals(3, results.size());
        assertEquals(
                List.of("TX-SLOW", "TX-FAST-1", "TX-FAST-2"),
                results.stream()
                        .map(r -> assertInstanceOf(ProcessingResult.Approved.class, r).transaction().id())
                        .toList()
        );
    }

    @Test
    @DisplayName("retries transient execution failures without re-executing stateful upstream stages")
    void shouldRetryTransientExecutionFailureWithoutDoubleCountingStatefulStages() {
        AtomicInteger gatewayCalls = new AtomicInteger();
        AtomicInteger listenerCalls = new AtomicInteger();
        Instant now = Instant.parse("2026-12-17T12:00:00Z");

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .retryPolicy(RetryPolicy.fixed(3, Duration.ZERO))
                .addStage(new ValidationStage(new DailyLimitRule(new BigDecimal("150.00"))))
                .addStage(new FraudCheckStage(new BigDecimal("50000"), 2, Duration.ofMinutes(1), Set.of()))
                .addStage(new ExecutionStage(tx -> {
                    if (gatewayCalls.incrementAndGet() < 3) {
                        throw new GatewayTimeoutException("Transient gateway timeout");
                    }
                }))
                .addListener(result -> listenerCalls.incrementAndGet())
                .build();

        ProcessingResult first = pipeline.execute(
                new Transaction("TX-1", "ACC-1", new BigDecimal("100.00"), "USD", now)
        );
        ProcessingResult second = pipeline.execute(
                new Transaction("TX-2", "ACC-1", new BigDecimal("50.00"), "USD", now.plusSeconds(5))
        );

        assertInstanceOf(ProcessingResult.Approved.class, first);
        assertInstanceOf(ProcessingResult.Approved.class, second);
        assertEquals(4, gatewayCalls.get(), "3 attempts for TX-1 + 1 attempt for TX-2");
        assertEquals(2, listenerCalls.get(), "Listener should only be notified once per transaction");
    }

    @Test
    @DisplayName("respects per-stage retry policies and avoids double-wrapping RetryingStage")
    void shouldRespectPerStagePolicyAndAvoidDoubleWrapping() {
        AtomicInteger noRetryCalls = new AtomicInteger();
        AtomicInteger explicitRetryingStageCalls = new AtomicInteger();

        PipelineStage explicitlyWrapped = new RetryingStage(
                (tx, next) -> {
                    if (explicitRetryingStageCalls.incrementAndGet() < 2) {
                        throw new GatewayTimeoutException("Once");
                    }
                    return next.proceed(tx);
                },
                RetryPolicy.fixed(2, Duration.ZERO)
        );

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .retryPolicy(RetryPolicy.fixed(4, Duration.ZERO))
                .addStage(explicitlyWrapped)
                .addStage(new ExecutionStage(tx -> {
                    noRetryCalls.incrementAndGet();
                    throw new GatewayTimeoutException("Gateway down");
                }), RetryPolicy.none())
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-OVERRIDE", "50.00"));

        ProcessingResult.Failed failed = assertInstanceOf(ProcessingResult.Failed.class, result);
        assertTrue(failed.retryable());
        assertEquals(2, explicitRetryingStageCalls.get(), "Explicit RetryingStage must not be wrapped again");
        assertEquals(1, noRetryCalls.get(), "Per-stage RetryPolicy.none() must override default retryPolicy");
    }

    @Test
    @DisplayName("keeps built pipeline immutable when builder is mutated afterwards")
    void shouldIsolateBuiltPipelineFromSubsequentBuilderMutations() {
        TransactionPipeline.Builder builder = TransactionPipeline.builder()
                .addStage((tx, next) -> next.proceed(tx));

        TransactionPipeline built = builder.build();
        builder.addStage((tx, next) -> new ProcessingResult.Rejected(tx.id(), "Added after build"));

        ProcessingResult result = built.execute(sampleTx("TX-IMMUTABLE", "25.00"));
        assertInstanceOf(ProcessingResult.Approved.class, result);
    }

    @Test
    @DisplayName("handles mixed retry outcomes concurrently in batch")
    void shouldHandleMixedRetryOutcomesConcurrentlyInBatch() {
        AtomicInteger tx1Attempts = new AtomicInteger();

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage(new ExecutionStage(tx -> {
                    if ("TX-RECOVER".equals(tx.id()) && tx1Attempts.incrementAndGet() == 1) {
                        throw new GatewayTimeoutException("First attempt failed");
                    }
                    if ("TX-PERM-FAIL".equals(tx.id())) {
                        throw new GatewayTimeoutException("Always down");
                    }
                }), RetryPolicy.fixed(2, Duration.ofMillis(1)))
                .build();

        List<ProcessingResult> results = pipeline.executeBatch(List.of(
                sampleTx("TX-RECOVER", "40.00"),
                sampleTx("TX-PERM-FAIL", "40.00")
        ));

        assertEquals(2, results.size());
        assertInstanceOf(ProcessingResult.Approved.class, results.get(0));
        ProcessingResult.Failed failed = assertInstanceOf(ProcessingResult.Failed.class, results.get(1));
        assertTrue(failed.retryable());
    }

    @Test
    @DisplayName("validates null arguments and duplicate RetryingStage wrapping")
    void shouldValidateNullArgumentsAndDuplicateRetryingStage() {
        TransactionPipeline pipeline = TransactionPipeline.builder().build();
        PipelineStage noop = (tx, next) -> next.proceed(tx);
        RetryingStage alreadyWrapped = new RetryingStage(noop, RetryPolicy.none());

        assertAll(
                () -> assertThrows(NullPointerException.class, () -> pipeline.execute(null)),
                () -> assertThrows(NullPointerException.class, () -> pipeline.executeBatch(null)),
                () -> assertThrows(RuntimeException.class,
                        () -> pipeline.executeBatch(Arrays.asList(sampleTx("TX-1", "10.00"), null))),
                () -> assertThrows(NullPointerException.class, () -> TransactionPipeline.builder().addStage(null)),
                () -> assertThrows(NullPointerException.class,
                        () -> TransactionPipeline.builder().addStage(null, RetryPolicy.none())),
                () -> assertThrows(NullPointerException.class,
                        () -> TransactionPipeline.builder().addStage(noop, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> TransactionPipeline.builder().addStage(alreadyWrapped, RetryPolicy.none())),
                () -> assertThrows(NullPointerException.class, () -> TransactionPipeline.builder().retryPolicy(null)),
                () -> assertThrows(NullPointerException.class, () -> TransactionPipeline.builder().addListener(null))
        );
    }
}
