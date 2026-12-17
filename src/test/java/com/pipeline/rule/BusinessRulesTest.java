package com.pipeline.rule;

import com.pipeline.model.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Business rules")
class BusinessRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    private static Transaction tx(String id, String accountId, String amount, String currency, Instant timestamp) {
        return new Transaction(
                id,
                accountId,
                amount != null ? new BigDecimal(amount) : null,
                currency,
                timestamp
        );
    }

    @Nested
    @DisplayName("RequiredFieldsRule")
    class RequiredFieldsRuleTests {

        private final RequiredFieldsRule rule = new RequiredFieldsRule();

        @Test
        @DisplayName("passes when all mandatory fields are present")
        void shouldPassWhenAllFieldsPresent() {
            assertTrue(rule.validate(tx("TX-1", "ACC-1", "10.00", "USD", NOW)).isEmpty());
        }

        @Test
        @DisplayName("does not reject zero or negative amount because presence only checks null")
        void shouldAllowNonPositiveNumericAmounts() {
            assertTrue(rule.validate(tx("TX-1", "ACC-1", "0.00", "USD", NOW)).isEmpty());
            assertTrue(rule.validate(tx("TX-2", "ACC-1", "-1.00", "USD", NOW)).isEmpty());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidFieldCases")
        @DisplayName("rejects missing or blank mandatory fields with specific reason")
        void shouldRejectMissingOrBlankFields(String label, Transaction invalidTx, String expectedReason) {
            Optional<String> result = rule.validate(invalidTx);

            assertEquals(Optional.of(expectedReason), result);
        }

        static Stream<Arguments> invalidFieldCases() {
            return Stream.of(
                    Arguments.of("null id", tx(null, "ACC-1", "10.00", "USD", NOW), "Transaction ID is required"),
                    Arguments.of("blank id", tx("   ", "ACC-1", "10.00", "USD", NOW), "Transaction ID is required"),
                    Arguments.of("null accountId", tx("TX-1", null, "10.00", "USD", NOW), "Account ID is required"),
                    Arguments.of("blank accountId", tx("TX-1", "\t ", "10.00", "USD", NOW), "Account ID is required"),
                    Arguments.of("null amount", tx("TX-1", "ACC-1", null, "USD", NOW), "Transaction amount is required"),
                    Arguments.of("null currency", tx("TX-1", "ACC-1", "10.00", null, NOW), "Currency is required"),
                    Arguments.of("blank currency", tx("TX-1", "ACC-1", "10.00", "  ", NOW), "Currency is required"),
                    Arguments.of("null timestamp", tx("TX-1", "ACC-1", "10.00", "USD", null), "Timestamp is required")
            );
        }

        @Test
        @DisplayName("throws NullPointerException when transaction is null")
        void shouldRejectNullTransaction() {
            assertThrows(NullPointerException.class, () -> rule.validate(null));
        }
    }

    @Nested
    @DisplayName("PositiveAmountRule")
    class PositiveAmountRuleTests {

        private final PositiveAmountRule rule = new PositiveAmountRule();

        @ParameterizedTest
        @ValueSource(strings = {"0.0001", "0.01", "1", "999999.99"})
        @DisplayName("accepts strictly positive amounts")
        void shouldAcceptPositiveAmounts(String amount) {
            assertTrue(rule.validate(tx("TX-1", "ACC-1", amount, "USD", NOW)).isEmpty());
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "0.00", "-0.01", "-5.00"})
        @DisplayName("rejects zero and negative amounts")
        void shouldRejectZeroOrNegativeAmounts(String amount) {
            assertEquals(
                    Optional.of("Amount must be positive"),
                    rule.validate(tx("TX-2", "ACC-1", amount, "USD", NOW))
            );
        }

        @Test
        @DisplayName("rejects null amount and throws on null transaction")
        void shouldRejectNullAmountAndNullTransaction() {
            assertEquals(
                    Optional.of("Transaction amount is required"),
                    rule.validate(tx("TX-3", "ACC-1", null, "USD", NOW))
            );
            assertThrows(NullPointerException.class, () -> rule.validate(null));
        }
    }

    @Nested
    @DisplayName("SupportedCurrencyRule")
    class SupportedCurrencyRuleTests {

        @ParameterizedTest
        @ValueSource(strings = {"USD", " usd ", "eur", "Gbp", "egp"})
        @DisplayName("normalizes case and whitespace for default supported currencies")
        void shouldNormalizeCaseAndAcceptDefaultCurrencies(String currency) {
            SupportedCurrencyRule rule = new SupportedCurrencyRule();

            assertTrue(rule.validate(tx("TX-1", "ACC-1", "10.00", currency, NOW)).isEmpty());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("rejects null or blank currency")
        void shouldRejectNullOrBlankCurrency(String currency) {
            SupportedCurrencyRule rule = new SupportedCurrencyRule();

            assertEquals(
                    Optional.of("Currency is required"),
                    rule.validate(tx("TX-2", "ACC-1", "10.00", currency, NOW))
            );
        }

        @Test
        @DisplayName("rejects unsupported currency and supports custom currency sets")
        void shouldSupportCustomCurrencySetAndRejectUnknown() {
            SupportedCurrencyRule defaultRule = new SupportedCurrencyRule();
            Optional<String> jpyResult = defaultRule.validate(tx("TX-3", "ACC-1", "10.00", "JPY", NOW));
            assertEquals(Optional.of("Unsupported currency: JPY"), jpyResult);

            Set<String> mutableSet = new HashSet<>(Set.of(" cad ", "jpy"));
            SupportedCurrencyRule customRule = new SupportedCurrencyRule(mutableSet);
            mutableSet.add("USD");

            assertTrue(customRule.validate(tx("TX-4", "ACC-1", "10.00", "CAD", NOW)).isEmpty());
            assertTrue(customRule.validate(tx("TX-5", "ACC-1", "10.00", "JPY", NOW)).isEmpty());
            assertTrue(customRule.validate(tx("TX-6", "ACC-1", "10.00", "USD", NOW)).isPresent());
        }

        @Test
        @DisplayName("validates constructor arguments and null transaction")
        void shouldRejectInvalidConfigurationAndNullTransaction() {
            assertThrows(NullPointerException.class, () -> new SupportedCurrencyRule(null));
            assertThrows(IllegalArgumentException.class, () -> new SupportedCurrencyRule(Set.of()));
            assertThrows(IllegalArgumentException.class, () -> new SupportedCurrencyRule(Set.of(" ")));
            assertThrows(IllegalArgumentException.class, () -> new SupportedCurrencyRule(new HashSet<>(Arrays.asList("USD", null))));
            assertThrows(NullPointerException.class, () -> new SupportedCurrencyRule().validate(null));
        }
    }

    @Nested
    @DisplayName("DailyLimitRule")
    class DailyLimitRuleTests {

        @Test
        @DisplayName("enforces cumulative limit per account and UTC calendar day")
        void shouldEnforcePerAccountDailyTotalAcrossTransactions() {
            DailyLimitRule rule = new DailyLimitRule(new BigDecimal("10000.00"));
            Instant endOfDay = Instant.parse("2026-12-17T23:59:59Z");
            Instant nextUtcDay = Instant.parse("2026-12-18T00:00:00Z");

            assertTrue(rule.validate(tx("TX-1", "ACC-1", "6000.00", "USD", NOW)).isEmpty());
            assertTrue(rule.validate(tx("TX-2", "ACC-1", "4000.00", "USD", endOfDay)).isEmpty());

            Optional<String> overLimit = rule.validate(tx("TX-3", "ACC-1", "0.01", "USD", endOfDay));
            assertTrue(overLimit.isPresent());
            assertTrue(overLimit.get().contains("ACC-1"));

            // Different account and next UTC day should both have independent limits
            assertTrue(rule.validate(tx("TX-4", "ACC-2", "10000.00", "USD", NOW)).isEmpty());
            assertTrue(rule.validate(tx("TX-5", "ACC-1", "5000.00", "USD", nextUtcDay)).isEmpty());
        }

        @Test
        @DisplayName("does not consume remaining limit when rejected or given non-positive amounts")
        void shouldNotMutateTotalOnRejectedOrNonPositiveAmounts() {
            DailyLimitRule rule = new DailyLimitRule(new BigDecimal("1000.00"));

            assertTrue(rule.validate(tx("TX-1", "ACC-1", "600.00", "USD", NOW)).isEmpty());
            // Non-positive amounts are ignored by DailyLimitRule so they must not restore limit
            assertTrue(rule.validate(tx("TX-2", "ACC-1", "0.00", "USD", NOW)).isEmpty());
            assertTrue(rule.validate(tx("TX-3", "ACC-1", "-500.00", "USD", NOW)).isEmpty());

            // Over-limit tx is rejected and must not consume remaining 400.00 allowance
            assertTrue(rule.validate(tx("TX-4", "ACC-1", "400.01", "USD", NOW)).isPresent());
            assertTrue(rule.validate(tx("TX-5", "ACC-1", "400.00", "USD", NOW)).isEmpty());
        }

        @Test
        @DisplayName("rejects missing required fields without throwing")
        void shouldRejectMissingFieldsGracefully() {
            DailyLimitRule rule = new DailyLimitRule(new BigDecimal("500.00"));

            assertEquals(Optional.of("Account ID is required"), rule.validate(tx("TX-1", " ", "10.00", "USD", NOW)));
            assertEquals(Optional.of("Transaction amount is required"), rule.validate(tx("TX-2", "ACC-1", null, "USD", NOW)));
            assertEquals(Optional.of("Timestamp is required"), rule.validate(tx("TX-3", "ACC-1", "10.00", "USD", null)));
        }

        @Test
        @DisplayName("remains thread-safe under concurrent virtual threads")
        void shouldBeThreadSafeUnderConcurrentVirtualThreads() throws Exception {
            DailyLimitRule rule = new DailyLimitRule(new BigDecimal("5000"));
            int totalTasks = 40;

            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Optional<String>>> futures = new ArrayList<>();
                for (int i = 0; i < totalTasks; i++) {
                    String txId = "TX-" + i;
                    futures.add(executor.submit(() -> rule.validate(tx(txId, "ACC-CONC", "500", "USD", NOW))));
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

                assertEquals(10, approvedCount);
                assertEquals(30, rejectedCount);
            }
        }

        @Test
        @DisplayName("validates constructor arguments and null transaction")
        void shouldRejectInvalidLimitAndNullTransaction() {
            assertThrows(NullPointerException.class, () -> new DailyLimitRule(null));
            assertThrows(IllegalArgumentException.class, () -> new DailyLimitRule(BigDecimal.ZERO));
            assertThrows(IllegalArgumentException.class, () -> new DailyLimitRule(new BigDecimal("-100")));
            assertThrows(NullPointerException.class, () -> new DailyLimitRule(BigDecimal.TEN).validate(null));
        }
    }
}
