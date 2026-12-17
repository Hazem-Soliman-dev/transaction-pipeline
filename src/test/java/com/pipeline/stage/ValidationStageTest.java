package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.PositiveAmountRule;
import com.pipeline.rule.SupportedCurrencyRule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ValidationStageTest {

    private Transaction sampleTx(String amount, String currency) {
        return new Transaction("TX-1", "ACC-1", new BigDecimal(amount), currency, Instant.now());
    }

    @Test
    void shouldProceedWhenAllRulesPass() {
        ValidationStage stage = new ValidationStage(List.of(
                new PositiveAmountRule(),
                new SupportedCurrencyRule()
        ));
        AtomicBoolean nextCalled = new AtomicBoolean(false);

        ProcessingResult result = stage.process(sampleTx("150.00", "USD"), tx -> {
            nextCalled.set(true);
            return new ProcessingResult.Approved(tx, tx.amount());
        });

        assertTrue(nextCalled.get());
        assertInstanceOf(ProcessingResult.Approved.class, result);
    }

    @Test
    void shouldShortCircuitOnFirstFailingRule() {
        AtomicBoolean secondRuleCalled = new AtomicBoolean(false);
        AtomicBoolean nextCalled = new AtomicBoolean(false);

        ValidationStage stage = new ValidationStage(
                new PositiveAmountRule(),
                tx -> {
                    secondRuleCalled.set(true);
                    return Optional.empty();
                }
        );

        ProcessingResult result = stage.process(sampleTx("-10.00", "USD"), tx -> {
            nextCalled.set(true);
            return new ProcessingResult.Approved(tx, tx.amount());
        });

        ProcessingResult.Rejected rejected = assertInstanceOf(ProcessingResult.Rejected.class, result);
        assertEquals("Amount must be positive", rejected.reason());
        assertFalse(secondRuleCalled.get(), "Second rule must not run after first failure");
        assertFalse(nextCalled.get(), "Next stage must not run after rejection");
    }

    @Test
    void shouldRejectNullRulesList() {
        assertThrows(NullPointerException.class, () -> new ValidationStage((List<com.pipeline.rule.TransactionRule>) null));
    }
}
