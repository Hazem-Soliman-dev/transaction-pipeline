package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class FraudCheckStageTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-17T10:00:00Z");

    private Transaction tx(String id, String accountId, String amount, Instant time) {
        return new Transaction(id, accountId, new BigDecimal(amount), "USD", time);
    }

    private StageChain approveNext() {
        return t -> new ProcessingResult.Approved(t, t.amount());
    }

    @Test
    void shouldRejectBlockedAccount() {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                5,
                Duration.ofMinutes(1),
                Set.of("ACC-BLOCKED")
        );

        ProcessingResult result = stage.process(
                tx("TX-1", "ACC-BLOCKED", "100.00", BASE_TIME),
                approveNext()
        );

        assertInstanceOf(ProcessingResult.Rejected.class, result);
    }

    @Test
    void shouldRejectAboveThresholdAndAllowExactThreshold() {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("5000.00"),
                5,
                Duration.ofMinutes(1),
                Set.of()
        );

        ProcessingResult allowed = stage.process(tx("TX-1", "ACC-1", "5000.00", BASE_TIME), approveNext());
        ProcessingResult rejected = stage.process(tx("TX-2", "ACC-1", "5000.01", BASE_TIME.plusSeconds(1)), approveNext());

        assertInstanceOf(ProcessingResult.Approved.class, allowed);
        assertInstanceOf(ProcessingResult.Rejected.class, rejected);
    }

    @Test
    void shouldEnforceVelocityLimitWithinWindowAndResetAfterWindow() {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                3,
                Duration.ofSeconds(30),
                Set.of()
        );

        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-1", "ACC-1", "10.00", BASE_TIME), approveNext()));
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-2", "ACC-1", "10.00", BASE_TIME.plusSeconds(5)), approveNext()));
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-3", "ACC-1", "10.00", BASE_TIME.plusSeconds(10)), approveNext()));

        // 4th transaction within 30s should be rejected
        assertInstanceOf(ProcessingResult.Rejected.class,
                stage.process(tx("TX-4", "ACC-1", "10.00", BASE_TIME.plusSeconds(15)), approveNext()));

        // Another account is unaffected
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-5", "ACC-2", "10.00", BASE_TIME.plusSeconds(15)), approveNext()));

        // After the 30s window elapses past all prior timestamps, ACC-1 can transact again
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-6", "ACC-1", "10.00", BASE_TIME.plusSeconds(45)), approveNext()));
    }

    @Test
    void shouldEnforceVelocityThreadSafelyAcrossVirtualThreads() throws Exception {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                4,
                Duration.ofMinutes(1),
                Set.of()
        );

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ProcessingResult>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String txId = "TX-" + i;
                Instant txTime = BASE_TIME.plusMillis(i);
                futures.add(executor.submit(() ->
                        stage.process(tx(txId, "ACC-BURST", "20.00", txTime), approveNext())));
            }

            long approved = 0;
            long rejected = 0;
            for (Future<ProcessingResult> future : futures) {
                if (future.get() instanceof ProcessingResult.Approved) {
                    approved++;
                } else {
                    rejected++;
                }
            }

            assertEquals(4, approved);
            assertEquals(4, rejected);
        }
    }

    @Test
    void shouldValidateConstructorArguments() {
        assertThrows(IllegalArgumentException.class, () ->
                new FraudCheckStage(BigDecimal.ZERO, 5, Duration.ofMinutes(1), Set.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new FraudCheckStage(BigDecimal.TEN, 0, Duration.ofMinutes(1), Set.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new FraudCheckStage(BigDecimal.TEN, 5, Duration.ZERO, Set.of()));
    }
}
