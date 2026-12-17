package com.pipeline.rule;

import com.pipeline.model.Transaction;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates that the transaction amount is strictly positive.
 */
public class PositiveAmountRule implements TransactionRule {

    @Override
    public Optional<String> validate(Transaction tx) {
        Objects.requireNonNull(tx, "Transaction must not be null");

        if (tx.amount() == null) {
            return Optional.of("Transaction amount is required");
        }
        if (tx.amount().compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of("Amount must be positive");
        }
        return Optional.empty();
    }
}
