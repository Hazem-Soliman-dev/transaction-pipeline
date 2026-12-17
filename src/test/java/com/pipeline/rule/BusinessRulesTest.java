package com.pipeline.rule;

import com.pipeline.model.Transaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class BusinessRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    private Transaction tx(String id, String accountId, String amount, String currency, Instant timestamp) {
        return new Transaction(
                id,
                accountId,
                amount != null ? new BigDecimal(amount) : null,
                currency,
                timestamp
        );
    }

    @Test
    void requiredFieldsRuleShouldPassWhenAllFieldsPresent() {
        RequiredFieldsRule rule = new RequiredFieldsRule();

        Optional<String> result = rule.validate(tx("TX-1", "ACC-1", "10.00", "USD", NOW));

        assertTrue(result.isEmpty());
    }

    @Test
    void requiredFieldsRuleShouldRejectMissingOrBlankFields() {
        RequiredFieldsRule rule = new RequiredFieldsRule();

        assertTrue(rule.validate(tx(" ", "ACC-1", "10.00", "USD", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-1", null, "10.00", "USD", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-1", "ACC-1", null, "USD", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-1", "ACC-1", "10.00", "  ", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-1", "ACC-1", "10.00", "USD", null)).isPresent());
    }

    @Test
    void positiveAmountRuleShouldAcceptPositiveAndRejectZeroOrNegative() {
        PositiveAmountRule rule = new PositiveAmountRule();

        assertTrue(rule.validate(tx("TX-1", "ACC-1", "0.01", "USD", NOW)).isEmpty());
        assertTrue(rule.validate(tx("TX-2", "ACC-1", "0.00", "USD", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-3", "ACC-1", "-5.00", "USD", NOW)).isPresent());
        assertTrue(rule.validate(tx("TX-4", "ACC-1", null, "USD", NOW)).isPresent());
    }

    @Test
    void supportedCurrencyRuleShouldNormalizeCaseAndRejectUnknownCurrency() {
        SupportedCurrencyRule rule = new SupportedCurrencyRule();

        assertTrue(rule.validate(tx("TX-1", "ACC-1", "10.00", " usd ", NOW)).isEmpty());
        assertTrue(rule.validate(tx("TX-2", "ACC-1", "10.00", "EUR", NOW)).isEmpty());

        Optional<String> rejected = rule.validate(tx("TX-3", "ACC-1", "10.00", "JPY", NOW));
        assertTrue(rejected.isPresent());
        assertTrue(rejected.get().contains("JPY"));
    }

    @Test
    void supportedCurrencyRuleShouldRejectInvalidConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new SupportedCurrencyRule(Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new SupportedCurrencyRule(Set.of(" ")));
    }

    @Test
    void dailyLimitRuleShouldEnforcePerAccountDailyTotalAcrossTransactions() {
        DailyLimitRule rule = new DailyLimitRule(new BigDecimal("10000.00"));
        Instant nextDay = NOW.plusSeconds(86_400);

        assertTrue(rule.validate(tx("TX-1", "ACC-1", "6000.00", "USD", NOW)).isEmpty());
        assertTrue(rule.validate(tx("TX-2", "ACC-1", "4000.00", "USD", NOW.plusSeconds(60))).isEmpty());

        Optional<String> overLimit = rule.validate(tx("TX-3", "ACC-1", "0.01", "USD", NOW.plusSeconds(120)));
        assertTrue(overLimit.isPresent());

        // Different account and next UTC day should both have independent limits
        assertTrue(rule.validate(tx("TX-4", "ACC-2", "10000.00", "USD", NOW)).isEmpty());
        assertTrue(rule.validate(tx("TX-5", "ACC-1", "5000.00", "USD", nextDay)).isEmpty());
    }

    @Test
    void dailyLimitRuleShouldBeThreadSafeUnderConcurrentVirtualThreads() throws Exception {
        DailyLimitRule rule = new DailyLimitRule(new BigDecimal("5000"));
        int totalTasks = 10;

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Optional<String>>> futures = new ArrayList<>();
            for (int i = 0; i < totalTasks; i++) {
                String txId = "TX-" + i;
                futures.add(executor.submit(() -> rule.validate(tx(txId, "ACC-CONC", "1000", "USD", NOW))));
            }

            long approvedCount = 0;
            long rejectedCount = 0;
            for (Future<Optional<String>> future : futures) {
                if (future.get().isEmpty()) {
                    approvedCount++;
                } else {
                    rejectedCount++;
                }
            }

            assertEquals(5, approvedCount);
            assertEquals(5, rejectedCount);
        }
    }

    @Test
    void dailyLimitRuleShouldRejectNonPositiveLimit() {
        assertThrows(IllegalArgumentException.class, () -> new DailyLimitRule(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new DailyLimitRule(new BigDecimal("-100")));
    }
}
