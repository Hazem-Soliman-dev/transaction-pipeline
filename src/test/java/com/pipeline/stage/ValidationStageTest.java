package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.PositiveAmountRule;
import com.pipeline.rule.SupportedCurrencyRule;
import com.pipeline.rule.TransactionRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ValidationStage")
class ValidationStageTest {

    private Transaction sampleTx(String amount, String currency) {
        return new Transaction("TX-1", "ACC-1", new BigDecimal(amount), currency, Instant.now());
    }

    @Test
    @DisplayName("proceeds when all configured rules pass")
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
    @DisplayName("proceeds immediately when configured with zero rules")
    void shouldProceedWhenNoRulesConfigured() {
        ValidationStage emptyListStage = new ValidationStage(List.of());
        ValidationStage emptyVarargsStage = new ValidationStage();

        ProcessingResult first = emptyListStage.process(sampleTx("-1.00", "ZZZ"), tx -> new ProcessingResult.Approved(tx, tx.amount()));
        ProcessingResult second = emptyVarargsStage.process(sampleTx("-1.00", "ZZZ"), tx -> new ProcessingResult.Approved(tx, tx.amount()));

        assertInstanceOf(ProcessingResult.Approved.class, first);
        assertInstanceOf(ProcessingResult.Approved.class, second);
    }

    @Test
    @DisplayName("evaluates rules in order and short-circuits on first failure")
    void shouldShortCircuitOnFirstFailingRule() {
        List<String> evaluationOrder = new ArrayList<>();
        AtomicBoolean thirdRuleCalled = new AtomicBoolean(false);
        AtomicBoolean nextCalled = new AtomicBoolean(false);

        ValidationStage stage = new ValidationStage(
                tx -> {
                    evaluationOrder.add("first");
                    return Optional.empty();
                },
                tx -> {
                    evaluationOrder.add("second");
                    return Optional.of("Amount must be positive");
                },
                tx -> {
                    thirdRuleCalled.set(true);
                    return Optional.empty();
                }
        );

        ProcessingResult result = stage.process(sampleTx("-10.00", "USD"), tx -> {
            nextCalled.set(true);
            return new ProcessingResult.Approved(tx, tx.amount());
        });

        ProcessingResult.Rejected rejected = assertInstanceOf(ProcessingResult.Rejected.class, result);
        assertEquals("TX-1", rejected.transactionId());
        assertEquals("Amount must be positive", rejected.reason());
        assertEquals(List.of("first", "second"), evaluationOrder);
        assertFalse(thirdRuleCalled.get(), "Third rule must not run after earlier failure");
        assertFalse(nextCalled.get(), "Next stage must not run after rejection");
    }

    @Test
    @DisplayName("defensively copies rules list so post-construction mutations have no effect")
    void shouldDefensivelyCopyRulesList() {
        List<TransactionRule> mutableRules = new ArrayList<>();
        mutableRules.add(new PositiveAmountRule());
        ValidationStage stage = new ValidationStage(mutableRules);

        mutableRules.add(tx -> Optional.of("Should not be evaluated"));

        ProcessingResult result = stage.process(sampleTx("25.00", "USD"), tx -> new ProcessingResult.Approved(tx, tx.amount()));

        assertInstanceOf(ProcessingResult.Approved.class, result);
    }

    @Test
    @DisplayName("validates null constructor arguments and null process arguments")
    void shouldRejectNullArguments() {
        ValidationStage stage = new ValidationStage(new PositiveAmountRule());
        Transaction validTx = sampleTx("10.00", "USD");

        assertAll(
                () -> assertThrows(NullPointerException.class, () -> new ValidationStage((List<TransactionRule>) null)),
                () -> assertThrows(NullPointerException.class, () -> new ValidationStage((TransactionRule[]) null)),
                () -> assertThrows(NullPointerException.class, () -> new ValidationStage((TransactionRule) null)),
                () -> assertThrows(NullPointerException.class, () -> stage.process(null, tx -> new ProcessingResult.Approved(tx, tx.amount()))),
                () -> assertThrows(NullPointerException.class, () -> stage.process(validTx, null))
        );
    }
}
