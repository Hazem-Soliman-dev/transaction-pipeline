package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Screens transactions for fraud indicators: blocked accounts, abnormally high amounts,
 * and excessive transaction velocity per account within a sliding time window.
 */
public class FraudCheckStage implements PipelineStage {

    private static final BigDecimal DEFAULT_HIGH_AMOUNT_THRESHOLD = new BigDecimal("50000");
    private static final int DEFAULT_MAX_TRANSACTIONS_PER_WINDOW = 5;
    private static final Duration DEFAULT_VELOCITY_WINDOW = Duration.ofMinutes(1);

    private final BigDecimal highAmountThreshold;
    private final int maxTransactionsPerWindow;
    private final Duration velocityWindow;
    private final Set<String> blockedAccounts;
    private final ConcurrentMap<String, AccountVelocity> velocityByAccount = new ConcurrentHashMap<>();

    public FraudCheckStage() {
        this(
                DEFAULT_HIGH_AMOUNT_THRESHOLD,
                DEFAULT_MAX_TRANSACTIONS_PER_WINDOW,
                DEFAULT_VELOCITY_WINDOW,
                Set.of()
        );
    }

    public FraudCheckStage(
            BigDecimal highAmountThreshold,
            int maxTransactionsPerWindow,
            Duration velocityWindow,
            Set<String> blockedAccounts
    ) {
        Objects.requireNonNull(highAmountThreshold, "High amount threshold must not be null");
        Objects.requireNonNull(velocityWindow, "Velocity window must not be null");
        Objects.requireNonNull(blockedAccounts, "Blocked accounts must not be null");

        if (highAmountThreshold.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("High amount threshold must be positive");
        }
        if (maxTransactionsPerWindow <= 0) {
            throw new IllegalArgumentException("Max transactions per window must be positive");
        }
        if (velocityWindow.isNegative() || velocityWindow.isZero()) {
            throw new IllegalArgumentException("Velocity window must be positive");
        }

        this.highAmountThreshold = highAmountThreshold;
        this.maxTransactionsPerWindow = maxTransactionsPerWindow;
        this.velocityWindow = velocityWindow;
        this.blockedAccounts = Set.copyOf(blockedAccounts);
    }

    @Override
    public ProcessingResult process(Transaction tx, StageChain next) {
        Objects.requireNonNull(tx, "Transaction must not be null");
        Objects.requireNonNull(next, "StageChain must not be null");

        if (tx.accountId() == null || tx.accountId().isBlank()) {
            return new ProcessingResult.Rejected(tx.id(), "Account ID is required for fraud check");
        }
        if (blockedAccounts.contains(tx.accountId())) {
            return new ProcessingResult.Rejected(tx.id(), "Account is blocked due to suspected fraud");
        }
        if (tx.amount() == null) {
            return new ProcessingResult.Rejected(tx.id(), "Transaction amount is required for fraud check");
        }
        if (tx.amount().compareTo(highAmountThreshold) > 0) {
            return new ProcessingResult.Rejected(
                    tx.id(),
                    "Transaction amount exceeds fraud threshold of " + highAmountThreshold
            );
        }
        if (tx.timestamp() == null) {
            return new ProcessingResult.Rejected(tx.id(), "Timestamp is required for fraud check");
        }

        AccountVelocity velocity = velocityByAccount.computeIfAbsent(tx.accountId(), ignored -> new AccountVelocity());
        if (velocity.recordAndCheckExceeded(tx.timestamp(), velocityWindow, maxTransactionsPerWindow)) {
            return new ProcessingResult.Rejected(
                    tx.id(),
                    "Velocity limit exceeded for account " + tx.accountId()
            );
        }

        return next.proceed(tx);
    }

    private static final class AccountVelocity {
        private final List<Instant> timestamps = new ArrayList<>();
        private Instant latestTimestamp = Instant.MIN;

        synchronized boolean recordAndCheckExceeded(Instant txTime, Duration window, int maxAllowed) {
            if (txTime.isAfter(latestTimestamp)) {
                latestTimestamp = txTime;
            }
            Instant pruneBefore = latestTimestamp.minus(window);
            timestamps.removeIf(t -> t.isBefore(pruneBefore));

            long inWindowCount = timestamps.stream()
                    .filter(t -> Duration.between(t, txTime).abs().compareTo(window) <= 0)
                    .count();
            if (inWindowCount >= maxAllowed) {
                return true;
            }
            timestamps.add(txTime);
            return false;
        }
    }
}
