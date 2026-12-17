package com.pipeline.stage;

import com.pipeline.engine.TransactionPipeline;
import com.pipeline.exception.GatewayTimeoutException;
import com.pipeline.exception.InvalidAccountException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.DailyLimitRule;
import com.pipeline.rule.PositiveAmountRule;
import com.pipeline.rule.RequiredFieldsRule;
import com.pipeline.rule.SupportedCurrencyRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ExecutionStage")
class ExecutionStageTest {

    @Test
    @DisplayName("supports default no-op gateway executor and approves transaction")
    void shouldSupportDefaultNoOpConstructor() {
        ExecutionStage stage = new ExecutionStage();
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("50.00"), "USD", Instant.now());

        ProcessingResult result = stage.process(tx, t -> new ProcessingResult.Approved(t, t.amount()));

        ProcessingResult.Approved approved = assertInstanceOf(ProcessingResult.Approved.class, result);
        assertSame(tx, approved.transaction());
    }

    @Test
    @DisplayName("invokes gateway executor with current transaction before calling next stage")
    void shouldInvokeGatewayExecutorAndApprove() {
        AtomicReference<Transaction> seenByGateway = new AtomicReference<>();
        ExecutionStage stage = new ExecutionStage(seenByGateway::set);
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("50.00"), "USD", Instant.now());

        ProcessingResult result = stage.process(tx, t -> new ProcessingResult.Approved(t, t.amount()));

        assertSame(tx, seenByGateway.get());
        assertInstanceOf(ProcessingResult.Approved.class, result);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("throws InvalidAccountException for null or blank account without invoking gateway or next stage")
    void shouldThrowInvalidAccountExceptionForNullOrBlankAccount(String accountId) {
        AtomicBoolean gatewayCalled = new AtomicBoolean(false);
        AtomicBoolean nextCalled = new AtomicBoolean(false);
        ExecutionStage stage = new ExecutionStage(tx -> gatewayCalled.set(true));
        Transaction tx = new Transaction("TX-1", accountId, new BigDecimal("50.00"), "USD", Instant.now());

        assertThrows(InvalidAccountException.class,
                () -> stage.process(tx, t -> {
                    nextCalled.set(true);
                    return new ProcessingResult.Approved(t, t.amount());
                }));
        assertFalse(gatewayCalled.get());
        assertFalse(nextCalled.get());
    }

    @Test
    @DisplayName("propagates gateway exception without calling next stage")
    void shouldPropagateGatewayFailureWithoutCallingNext() {
        AtomicBoolean nextCalled = new AtomicBoolean(false);
        ExecutionStage stage = new ExecutionStage(tx -> {
            throw new GatewayTimeoutException("Timeout");
        });
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("50.00"), "USD", Instant.now());

        assertThrows(GatewayTimeoutException.class, () -> stage.process(tx, t -> {
            nextCalled.set(true);
            return new ProcessingResult.Approved(t, t.amount());
        }));
        assertFalse(nextCalled.get());
    }

    @Test
    @DisplayName("validates constructor and process null arguments")
    void shouldRejectNullArguments() {
        ExecutionStage stage = new ExecutionStage();
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("50.00"), "USD", Instant.now());

        assertAll(
                () -> assertThrows(NullPointerException.class, () -> new ExecutionStage(null)),
                () -> assertThrows(NullPointerException.class, () -> stage.process(null, t -> new ProcessingResult.Approved(t, t.amount()))),
                () -> assertThrows(NullPointerException.class, () -> stage.process(tx, null))
        );
    }

    @Test
    @DisplayName("executes full concrete pipeline end-to-end across mixed outcomes")
    void shouldExecuteFullConcretePipelineEndToEnd() {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage(new ValidationStage(List.of(
                        new RequiredFieldsRule(),
                        new PositiveAmountRule(),
                        new SupportedCurrencyRule(),
                        new DailyLimitRule(new BigDecimal("10000"))
                )))
                .addStage(new FraudCheckStage(
                        new BigDecimal("50000"),
                        5,
                        Duration.ofMinutes(1),
                        Set.of("ACC-FRAUD")
                ))
                .addStage(new DiscountStage(new BigDecimal("0.05")))
                .addStage(new ExecutionStage(tx -> {
                    if ("TX-TIMEOUT".equals(tx.id())) {
                        throw new GatewayTimeoutException("Gateway unreachable");
                    }
                }))
                .build();

        Instant now = Instant.parse("2026-12-17T11:00:00Z");
        List<ProcessingResult> results = pipeline.executeBatch(List.of(
                new Transaction("TX-OK", "ACC-1", new BigDecimal("500.00"), "USD", now),
                new Transaction("TX-BAD-AMT", "ACC-2", new BigDecimal("-10.00"), "USD", now),
                new Transaction("TX-FRAUD", "ACC-FRAUD", new BigDecimal("100.00"), "EUR", now),
                new Transaction("TX-TIMEOUT", "ACC-3", new BigDecimal("200.00"), "GBP", now)
        ));

        assertEquals(4, results.size());

        ProcessingResult.Approved approved = assertInstanceOf(ProcessingResult.Approved.class, results.get(0));
        assertEquals(new BigDecimal("475.00"), approved.finalAmount());

        ProcessingResult.Rejected badAmt = assertInstanceOf(ProcessingResult.Rejected.class, results.get(1));
        assertEquals("Amount must be positive", badAmt.reason());

        assertInstanceOf(ProcessingResult.Rejected.class, results.get(2));

        ProcessingResult.Failed timeout = assertInstanceOf(ProcessingResult.Failed.class, results.get(3));
        assertTrue(timeout.retryable());
    }
}
