package com.pipeline;

import com.pipeline.engine.TransactionPipeline;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.DailyLimitRule;
import com.pipeline.rule.PositiveAmountRule;
import com.pipeline.rule.RequiredFieldsRule;
import com.pipeline.rule.SupportedCurrencyRule;
import com.pipeline.stage.DiscountStage;
import com.pipeline.stage.ExecutionStage;
import com.pipeline.stage.FraudCheckStage;
import com.pipeline.stage.ValidationStage;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                .addStage(new ValidationStage(List.of(
                        new RequiredFieldsRule(),
                        new PositiveAmountRule(),
                        new SupportedCurrencyRule(),
                        new DailyLimitRule(new BigDecimal("10000"))
                )))
                .addStage(new FraudCheckStage())
                .addStage(new DiscountStage(new BigDecimal("0.05")))
                .addStage(new ExecutionStage())
                // Audit listener
                .addListener(result -> System.out.println("[AUDIT] " + formatResult(result)))
                .build();

        List<Transaction> batch = List.of(
                new Transaction("TX-1", "ACC-100", new BigDecimal("500.00"), "USD", Instant.now()),
                new Transaction("TX-2", "ACC-200", new BigDecimal("-50.00"), "USD", Instant.now()),
                new Transaction("TX-3", "ACC-300", new BigDecimal("1200.00"), "EUR", Instant.now())
        );

        System.out.println("--- Single Execution ---");
        pipeline.execute(batch.getFirst());

        System.out.println("\n--- Batch Execution (Virtual Threads) ---");
        pipeline.executeBatch(batch);
    }

    private static String formatResult(ProcessingResult result) {
        return switch (result) {
            case ProcessingResult.Approved a ->
                    "APPROVED | " + a.transaction().id() + " | Final: " + a.finalAmount();
            case ProcessingResult.Rejected r ->
                    "REJECTED | " + r.transactionId() + " | Reason: " + r.reason();
            case ProcessingResult.Failed f ->
                    "FAILED   | " + f.transactionId() + " | Retryable: " + f.retryable() + " | " + f.error().getMessage();
        };
    }
}