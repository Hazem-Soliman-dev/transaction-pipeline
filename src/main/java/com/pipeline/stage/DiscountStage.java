package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Applies a configurable percentage discount to transactions meeting an optional minimum amount threshold.
 */
public class DiscountStage implements PipelineStage {

    private static final int MONETARY_SCALE = 2;

    private final BigDecimal discountRate;
    private final BigDecimal minimumAmount;

    public DiscountStage(BigDecimal discountRate) {
        this(discountRate, BigDecimal.ZERO);
    }

    public DiscountStage(BigDecimal discountRate, BigDecimal minimumAmount) {
        Objects.requireNonNull(discountRate, "Discount rate must not be null");
        Objects.requireNonNull(minimumAmount, "Minimum amount must not be null");

        if (discountRate.compareTo(BigDecimal.ZERO) < 0 || discountRate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Discount rate must be between 0 and 1 inclusive");
        }
        if (minimumAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Minimum amount must not be negative");
        }

        this.discountRate = discountRate;
        this.minimumAmount = minimumAmount;
    }

    @Override
    public ProcessingResult process(Transaction tx, StageChain next) {
        Objects.requireNonNull(tx, "Transaction must not be null");
        Objects.requireNonNull(next, "StageChain must not be null");

        if (tx.amount() == null) {
            return new ProcessingResult.Rejected(tx.id(), "Transaction amount must not be null");
        }

        if (discountRate.compareTo(BigDecimal.ZERO) == 0 || tx.amount().compareTo(minimumAmount) < 0) {
            return next.proceed(tx);
        }

        int targetScale = Math.max(tx.amount().scale(), MONETARY_SCALE);
        BigDecimal multiplier = BigDecimal.ONE.subtract(discountRate);
        BigDecimal discountedAmount = tx.amount()
                .multiply(multiplier)
                .setScale(targetScale, RoundingMode.HALF_UP);

        Transaction discountedTx = new Transaction(
                tx.id(),
                tx.accountId(),
                discountedAmount,
                tx.currency(),
                tx.timestamp()
        );
        return next.proceed(discountedTx);
    }
}
