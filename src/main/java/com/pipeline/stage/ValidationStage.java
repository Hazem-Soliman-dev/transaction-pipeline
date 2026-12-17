package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.rule.TransactionRule;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Evaluates a sequence of {@link TransactionRule}s and rejects the transaction on the first failure.
 */
public class ValidationStage implements PipelineStage {

    private final List<TransactionRule> rules;

    public ValidationStage(List<TransactionRule> rules) {
        Objects.requireNonNull(rules, "Rules must not be null");
        this.rules = List.copyOf(rules);
    }

    public ValidationStage(TransactionRule... rules) {
        this(List.of(Objects.requireNonNull(rules, "Rules must not be null")));
    }

    @Override
    public ProcessingResult process(Transaction tx, StageChain next) {
        Objects.requireNonNull(tx, "Transaction must not be null");
        Objects.requireNonNull(next, "StageChain must not be null");

        for (TransactionRule rule : rules) {
            Optional<String> violation = rule.validate(tx);
            if (violation.isPresent()) {
                return new ProcessingResult.Rejected(tx.id(), violation.get());
            }
        }
        return next.proceed(tx);
    }
}
