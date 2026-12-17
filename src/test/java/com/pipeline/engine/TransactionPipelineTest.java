package com.pipeline.engine;

import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.DailyLimitRule;
import com.pipeline.stage.ExecutionStage;
import com.pipeline.stage.FraudCheckStage;
import com.pipeline.stage.ValidationStage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TransactionPipelineTest {

    private Transaction sampleTx(String id, String amount) {
        return new Transaction(id, "ACC-1", new BigDecimal(amount), "USD", Instant.now());
    }

    @Test
    void shouldApproveWhenAllStagesProceed() {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> next.proceed(tx))
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-1", "100.00"));

        assertInstanceOf(ProcessingResult.Approved.class, result);
        assertEquals(new BigDecimal("100.00"), ((ProcessingResult.Approved) result).finalAmount());
    }

    @Test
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
    void shouldMapRetryablePipelineExceptionToFailedResult() {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> {
                    throw new GatewayTimeoutException("Timeout");
                })
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-3", "50.00"));

        assertInstanceOf(ProcessingResult.Failed.class, result);
        assertTrue(((ProcessingResult.Failed) result).retryable());
    }

    @Test
    void shouldIsolateBrokenListenerFromTransactionResult() {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addListener(res -> {
                    throw new RuntimeException("Audit DB down");
                })
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-4", "75.00"));

        assertInstanceOf(ProcessingResult.Approved.class, result);
    }

    @Test
    void shouldProcessBatchConcurrentlyWithVirtualThreads() {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage((tx, next) -> next.proceed(tx))
                .build();

        List<Transaction> batch = List.of(
                sampleTx("TX-1", "10.00"),
                sampleTx("TX-2", "20.00"),
                sampleTx("TX-3", "30.00")
        );

        List<ProcessingResult> results = pipeline.executeBatch(batch);

        assertEquals(3, results.size());
        assertTrue(results.stream().allMatch(r -> r instanceof ProcessingResult.Approved));
    }

    @Test
    void shouldRetryTransientExecutionFailureWithoutDoubleCountingStatefulStages() {
        AtomicInteger gatewayCalls = new AtomicInteger();
        AtomicInteger listenerCalls = new AtomicInteger();
        Instant now = Instant.parse("2026-12-17T12:00:00Z");

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .retryPolicy(RetryPolicy.fixed(3, Duration.ZERO))
                .addStage(new ValidationStage(new DailyLimitRule(new BigDecimal("150.00"))))
                .addStage(new FraudCheckStage(new BigDecimal("50000"), 2, Duration.ofMinutes(1), java.util.Set.of()))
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
    void shouldRespectPerStageNoRetryOverrideEvenWhenPipelineDefaultRetryIsConfigured() {
        AtomicInteger gatewayCalls = new AtomicInteger();
        AtomicInteger listenerCalls = new AtomicInteger();

        TransactionPipeline pipeline = TransactionPipeline.builder()
                .retryPolicy(RetryPolicy.fixed(3, Duration.ZERO))
                .addStage(new ExecutionStage(tx -> {
                    gatewayCalls.incrementAndGet();
                    throw new GatewayTimeoutException("Gateway down");
                }), RetryPolicy.none())
                .addListener(result -> listenerCalls.incrementAndGet())
                .build();

        ProcessingResult result = pipeline.execute(sampleTx("TX-NO-RETRY", "50.00"));

        ProcessingResult.Failed failed = assertInstanceOf(ProcessingResult.Failed.class, result);
        assertTrue(failed.retryable());
        assertEquals(1, gatewayCalls.get());
        assertEquals(1, listenerCalls.get());
    }

    @Test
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
}