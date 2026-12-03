package com.pipeline.rule;

import com.pipeline.model.Transaction;

import java.util.Optional;

@FunctionalInterface
public interface TransactionRule {
    Optional<String> validate(Transaction tx); // Empty = Valid, Present = Rejection Reason
}
