package com.pipeline.rule;

import com.pipeline.model.Transaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Enforces a thread-safe per-account daily cumulative spending limit (UTC day).
 */
public class DailyLimitRule implements TransactionRule {

    private record AccountDay(String accountId, LocalDate date) {}

    private final BigDecimal dailyLimit;
    private final ConcurrentMap<AccountDay, BigDecimal> dailyTotals = new ConcurrentHashMap<>();

    public DailyLimitRule(BigDecimal dailyLimit) {
        Objects.requireNonNull(dailyLimit, "Daily limit must not be null");
        if (dailyLimit.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Daily limit must be positive");
        }
        this.dailyLimit = dailyLimit;
    }

    @Override
    public Optional<String> validate(Transaction tx) {
        Objects.requireNonNull(tx, "Transaction must not be null");

        if (tx.accountId() == null || tx.accountId().isBlank()) {
            return Optional.of("Account ID is required");
        }
        if (tx.amount() == null) {
            return Optional.of("Transaction amount is required");
        }
        if (tx.timestamp() == null) {
            return Optional.of("Timestamp is required");
        }
        // Non-positive amounts are rejected by PositiveAmountRule; skip accumulating them here.
        if (tx.amount().compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }

        AccountDay key = new AccountDay(tx.accountId(), LocalDate.ofInstant(tx.timestamp(), ZoneOffset.UTC));
        AtomicBoolean exceeded = new AtomicBoolean(false);

        dailyTotals.compute(key, (k, existing) -> {
            BigDecimal current = existing != null ? existing : BigDecimal.ZERO;
            BigDecimal updated = current.add(tx.amount());
            if (updated.compareTo(dailyLimit) > 0) {
                exceeded.set(true);
                return existing;
            }
            return updated;
        });

        if (exceeded.get()) {
            return Optional.of("Daily limit of " + dailyLimit + " exceeded for account " + tx.accountId());
        }
        return Optional.empty();
    }
}
