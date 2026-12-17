package com.pipeline.rule;

import com.pipeline.model.Transaction;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates that the transaction currency belongs to an allowed set of ISO currency codes.
 */
public class SupportedCurrencyRule implements TransactionRule {

    private static final Set<String> DEFAULT_CURRENCIES = Set.of("USD", "EUR", "GBP", "EGP");

    private final Set<String> supportedCurrencies;

    public SupportedCurrencyRule() {
        this(DEFAULT_CURRENCIES);
    }

    public SupportedCurrencyRule(Set<String> supportedCurrencies) {
        Objects.requireNonNull(supportedCurrencies, "Supported currencies must not be null");
        if (supportedCurrencies.isEmpty()) {
            throw new IllegalArgumentException("Supported currencies must not be empty");
        }
        this.supportedCurrencies = supportedCurrencies.stream()
                .map(code -> {
                    if (code == null || code.isBlank()) {
                        throw new IllegalArgumentException("Currency code must not be null or blank");
                    }
                    return code.trim().toUpperCase(Locale.ROOT);
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Optional<String> validate(Transaction tx) {
        Objects.requireNonNull(tx, "Transaction must not be null");

        if (tx.currency() == null || tx.currency().isBlank()) {
            return Optional.of("Currency is required");
        }
        String normalized = tx.currency().trim().toUpperCase(Locale.ROOT);
        if (!supportedCurrencies.contains(normalized)) {
            return Optional.of("Unsupported currency: " + tx.currency());
        }
        return Optional.empty();
    }
}
