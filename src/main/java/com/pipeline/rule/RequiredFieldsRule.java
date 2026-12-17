package com.pipeline.rule;

import com.pipeline.model.Transaction;

import java.util.Objects;
import java.util.Optional;

/**
 * Validates that mandatory transaction fields are present and non-blank.
 */
public class RequiredFieldsRule implements TransactionRule {

    @Override
    public Optional<String> validate(Transaction tx) {
        Objects.requireNonNull(tx, "Transaction must not be null");

        if (isBlank(tx.id())) {
            return Optional.of("Transaction ID is required");
        }
        if (isBlank(tx.accountId())) {
            return Optional.of("Account ID is required");
        }
        if (tx.amount() == null) {
            return Optional.of("Transaction amount is required");
        }
        if (isBlank(tx.currency())) {
            return Optional.of("Currency is required");
        }
        if (tx.timestamp() == null) {
            return Optional.of("Timestamp is required");
        }
        return Optional.empty();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
