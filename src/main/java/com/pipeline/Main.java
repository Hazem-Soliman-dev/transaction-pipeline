package com.pipeline;

import com.pipeline.engine.TransactionPipeline;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        TransactionPipeline pipeline = TransactionPipeline.builder()
                // Temporary inline validation stage
                .addStage((tx, next) -> {
                    if (tx.amount().compareTo(BigDecimal.ZERO) <= 0) {
                        return new ProcessingResult.Rejected(tx.id(), "Amount must be positive");
                    }
                    return next.proceed(tx);
                })
                // Temporary inline 5% discount stage
                .addStage((tx, next) -> {
                    BigDecimal discounted = tx.amount().multiply(new BigDecimal("0.95"));
                    Transaction updated = new Transaction(
                            tx.id(), tx.accountId(), discounted, tx.currency(), tx.timestamp()
                    );
                    return next.proceed(updated);
                })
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