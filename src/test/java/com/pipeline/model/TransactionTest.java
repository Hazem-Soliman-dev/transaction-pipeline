package com.pipeline.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Transaction record")
class TransactionTest {

    @Test
    @DisplayName("exposes all record components and implements value equality")
    void shouldExposeComponentsAndSupportValueEquality() {
        Instant timestamp = Instant.parse("2026-12-17T10:15:30Z");
        Transaction first = new Transaction("TX-1", "ACC-1", new BigDecimal("250.00"), "USD", timestamp);
        Transaction second = new Transaction("TX-1", "ACC-1", new BigDecimal("250.00"), "USD", timestamp);
        Transaction differentAmount = new Transaction("TX-1", "ACC-1", new BigDecimal("300.00"), "USD", timestamp);

        assertAll(
                () -> assertEquals("TX-1", first.id()),
                () -> assertEquals("ACC-1", first.accountId()),
                () -> assertEquals(new BigDecimal("250.00"), first.amount()),
                () -> assertEquals("USD", first.currency()),
                () -> assertEquals(timestamp, first.timestamp()),
                () -> assertEquals(first, second),
                () -> assertEquals(first.hashCode(), second.hashCode()),
                () -> assertNotEquals(first, differentAmount)
        );
    }
}
