package com.pipeline.model;

import com.pipeline.exception.GatewayTimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ProcessingResult sealed hierarchy")
class ProcessingResultTest {

    @Test
    @DisplayName("supports exhaustive pattern matching across all permitted subtypes")
    void shouldSupportExhaustivePatternMatchingAcrossAllPermittedSubtypes() {
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("100.00"), "USD", Instant.EPOCH);
        GatewayTimeoutException timeout = new GatewayTimeoutException("Timed out");

        List<ProcessingResult> results = List.of(
                new ProcessingResult.Approved(tx, new BigDecimal("95.00")),
                new ProcessingResult.Rejected("TX-2", "Daily limit exceeded"),
                new ProcessingResult.Failed("TX-3", timeout, true)
        );

        List<String> summaries = results.stream()
                .map(result -> switch (result) {
                    case ProcessingResult.Approved a -> "APPROVED:" + a.transaction().id() + ":" + a.finalAmount();
                    case ProcessingResult.Rejected r -> "REJECTED:" + r.transactionId() + ":" + r.reason();
                    case ProcessingResult.Failed f -> "FAILED:" + f.transactionId() + ":" + f.retryable() + ":" + f.error().getMessage();
                })
                .toList();

        assertEquals(
                List.of(
                        "APPROVED:TX-1:95.00",
                        "REJECTED:TX-2:Daily limit exceeded",
                        "FAILED:TX-3:true:Timed out"
                ),
                summaries
        );
    }

    @Test
    @DisplayName("exposes record equality for Approved, Rejected, and Failed")
    void shouldImplementValueEqualityOnResultVariants() {
        Transaction tx = new Transaction("TX-1", "ACC-1", new BigDecimal("50.00"), "EUR", Instant.EPOCH);
        RuntimeException err = new RuntimeException("boom");

        assertAll(
                () -> assertEquals(
                        new ProcessingResult.Approved(tx, new BigDecimal("50.00")),
                        new ProcessingResult.Approved(tx, new BigDecimal("50.00"))
                ),
                () -> assertEquals(
                        new ProcessingResult.Rejected("TX-2", "Invalid"),
                        new ProcessingResult.Rejected("TX-2", "Invalid")
                ),
                () -> assertEquals(
                        new ProcessingResult.Failed("TX-3", err, false),
                        new ProcessingResult.Failed("TX-3", err, false)
                )
        );
    }
}
