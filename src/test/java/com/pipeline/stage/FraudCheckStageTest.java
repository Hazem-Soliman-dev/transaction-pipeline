package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("FraudCheckStage")
class FraudCheckStageTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-17T10:00:00Z");

    private Transaction tx(String id, String accountId, String amount, Instant time) {
        return new Transaction(id, accountId, amount != null ? new BigDecimal(amount) : null, "USD", time);
    }

    private StageChain approveNext() {
        return t -> new ProcessingResult.Approved(t, t.amount());
    }

    @Test
    @DisplayName("uses default threshold (50000) and default velocity (5 per minute)")
    void shouldUseDefaultConfigurationWhenConstructedWithNoArgs() {
        FraudCheckStage stage = new FraudCheckStage();

        assertInstanceOf(ProcessingResult.Rejected.class,
                stage.process(tx("TX-HIGH", "ACC-HIGH", "50000.01", BASE_TIME), approveNext()));

        for (int i = 1; i <= 5; i++) {
            assertInstanceOf(ProcessingResult.Approved.class,
                    stage.process(tx("TX-" + i, "ACC-VEL", "50000.00", BASE_TIME.plusSeconds(i)), approveNext()));
        }
        assertInstanceOf(ProcessingResult.Rejected.class,
                stage.process(tx("TX-6", "ACC-VEL", "10.00", BASE_TIME.plusSeconds(10)), approveNext()));
    }

    @Test
    @DisplayName("rejects blocked accounts and defensively copies blocked accounts set")
    void shouldRejectBlockedAccountAndDefensivelyCopySet() {
        Set<String> mutableBlocked = new HashSet<>(Set.of("ACC-BLOCKED"));
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                5,
                Duration.ofMinutes(1),
                mutableBlocked
        );
        mutableBlocked.add("ACC-ADDED-LATER");
        AtomicBoolean nextCalled = new AtomicBoolean(false);

        ProcessingResult blocked = stage.process(
                tx("TX-1", "ACC-BLOCKED", "100.00", BASE_TIME),
                t -> {
                    nextCalled.set(true);
                    return approveNext().proceed(t);
                }
        );
        ProcessingResult unblocked = stage.process(tx("TX-2", "ACC-ADDED-LATER", "100.00", BASE_TIME), approveNext());

        assertInstanceOf(ProcessingResult.Rejected.class, blocked);
        assertFalse(nextCalled.get());
        assertInstanceOf(ProcessingResult.Approved.class, unblocked);
    }

    @Test
    @DisplayName("rejects missing accountId, amount, or timestamp before touching next stage")
    void shouldRejectMissingRequiredTransactionFields() {
        FraudCheckStage stage = new FraudCheckStage();

        ProcessingResult blankAccount = stage.process(tx("TX-1", " ", "10.00", BASE_TIME), approveNext());
        ProcessingResult nullAmount = stage.process(tx("TX-2", "ACC-1", null, BASE_TIME), approveNext());
        ProcessingResult nullTimestamp = stage.process(tx("TX-3", "ACC-1", "10.00", null), approveNext());

        assertAll(
                () -> assertEquals("Account ID is required for fraud check", assertInstanceOf(ProcessingResult.Rejected.class, blankAccount).reason()),
                () -> assertEquals("Transaction amount is required for fraud check", assertInstanceOf(ProcessingResult.Rejected.class, nullAmount).reason()),
                () -> assertEquals("Timestamp is required for fraud check", assertInstanceOf(ProcessingResult.Rejected.class, nullTimestamp).reason())
        );
    }

    @Test
    @DisplayName("allows exact high-amount threshold and rejects above it")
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
    @DisplayName("enforces inclusive velocity window boundary and does not count rejected transactions")
    void shouldEnforceVelocityLimitWithinWindowAndResetAfterWindow() {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                2,
                Duration.ofSeconds(30),
                Set.of()
        );

        // High-amount rejection must not consume velocity quota
        assertInstanceOf(ProcessingResult.Rejected.class,
                stage.process(tx("TX-REJECT", "ACC-1", "60000.00", BASE_TIME), approveNext()));

        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-1", "ACC-1", "10.00", BASE_TIME), approveNext()));
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-2", "ACC-1", "10.00", BASE_TIME.plusSeconds(10)), approveNext()));

        // Exactly at window boundary (BASE_TIME + 30s) still includes TX-1 and TX-2
        assertInstanceOf(ProcessingResult.Rejected.class,
                stage.process(tx("TX-3", "ACC-1", "10.00", BASE_TIME.plusSeconds(30)), approveNext()));

        // Another account is unaffected
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-4", "ACC-2", "10.00", BASE_TIME.plusSeconds(30)), approveNext()));

        // 1 nanosecond past BASE_TIME + 30s prunes TX-1, leaving only TX-2 in window
        assertInstanceOf(ProcessingResult.Approved.class,
                stage.process(tx("TX-5", "ACC-1", "10.00", BASE_TIME.plusSeconds(30).plusNanos(1)), approveNext()));
    }

    @Test
    @DisplayName("enforces velocity thread-safely across concurrent virtual threads")
    void shouldEnforceVelocityThreadSafelyAcrossVirtualThreads() throws Exception {
        FraudCheckStage stage = new FraudCheckStage(
                new BigDecimal("50000"),
                4,
                Duration.ofMinutes(1),
                Set.of()
        );

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ProcessingResult>> futures = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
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
            assertEquals(12, rejected);
        }
    }

    @Test
    @DisplayName("validates constructor arguments and process parameters")
    void shouldValidateConstructorAndProcessArguments() {
        FraudCheckStage stage = new FraudCheckStage();
        Transaction validTx = tx("TX-1", "ACC-1", "10.00", BASE_TIME);

        assertAll(
                () -> assertThrows(NullPointerException.class, () ->
                        new FraudCheckStage(null, 5, Duration.ofMinutes(1), Set.of())),
                () -> assertThrows(NullPointerException.class, () ->
                        new FraudCheckStage(BigDecimal.TEN, 5, null, Set.of())),
                () -> assertThrows(NullPointerException.class, () ->
                        new FraudCheckStage(BigDecimal.TEN, 5, Duration.ofMinutes(1), null)),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new FraudCheckStage(BigDecimal.ZERO, 5, Duration.ofMinutes(1), Set.of())),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new FraudCheckStage(new BigDecimal("-1"), 5, Duration.ofMinutes(1), Set.of())),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new FraudCheckStage(BigDecimal.TEN, 0, Duration.ofMinutes(1), Set.of())),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new FraudCheckStage(BigDecimal.TEN, 5, Duration.ZERO, Set.of())),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new FraudCheckStage(BigDecimal.TEN, 5, Duration.ofSeconds(-1), Set.of())),
                () -> assertThrows(NullPointerException.class, () -> stage.process(null, approveNext())),
                () -> assertThrows(NullPointerException.class, () -> stage.process(validTx, null))
        );
    }
}
