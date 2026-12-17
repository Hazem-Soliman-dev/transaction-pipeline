package com.pipeline.stage;

import com.pipeline.exception.InvalidAccountException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Executes the final settlement step for a validated transaction via a configurable gateway action.
 */
public class ExecutionStage implements PipelineStage {

    private final Consumer<Transaction> gatewayExecutor;

    public ExecutionStage() {
        this(tx -> {});
    }

    public ExecutionStage(Consumer<Transaction> gatewayExecutor) {
        this.gatewayExecutor = Objects.requireNonNull(gatewayExecutor, "Gateway executor must not be null");
    }

    @Override
    public ProcessingResult process(Transaction tx, StageChain next) {
        Objects.requireNonNull(tx, "Transaction must not be null");
        Objects.requireNonNull(next, "StageChain must not be null");

        if (tx.accountId() == null || tx.accountId().isBlank()) {
            throw new InvalidAccountException("Account ID must not be blank");
        }

        gatewayExecutor.accept(tx);
        return next.proceed(tx);
    }
}
