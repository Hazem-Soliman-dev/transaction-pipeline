package com.pipeline.engine;

import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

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
}