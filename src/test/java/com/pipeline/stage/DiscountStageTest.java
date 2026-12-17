package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DiscountStageTest {

    private Transaction tx(String amount) {
        return new Transaction("TX-1", "ACC-1", new BigDecimal(amount), "USD", Instant.now());
    }

    private StageChain approveNext() {
        return t -> new ProcessingResult.Approved(t, t.amount());
    }

    @Test
    void shouldApplyPercentageDiscountWithMonetaryRounding() {
        DiscountStage stage = new DiscountStage(new BigDecimal("0.05"));

        ProcessingResult exact = stage.process(tx("500.00"), approveNext());
        ProcessingResult rounded = stage.process(tx("99.99"), approveNext());
        ProcessingResult wholeNumber = stage.process(tx("10"), approveNext());

        assertEquals(new BigDecimal("475.00"), ((ProcessingResult.Approved) exact).finalAmount());
        assertEquals(new BigDecimal("94.99"), ((ProcessingResult.Approved) rounded).finalAmount());
        assertEquals(new BigDecimal("9.50"), ((ProcessingResult.Approved) wholeNumber).finalAmount());
    }

    @Test
    void shouldRespectMinimumAmountThreshold() {
        DiscountStage stage = new DiscountStage(new BigDecimal("0.10"), new BigDecimal("100.00"));

        ProcessingResult belowThreshold = stage.process(tx("99.99"), approveNext());
        ProcessingResult atThreshold = stage.process(tx("100.00"), approveNext());

        assertEquals(new BigDecimal("99.99"), ((ProcessingResult.Approved) belowThreshold).finalAmount());
        assertEquals(new BigDecimal("90.00"), ((ProcessingResult.Approved) atThreshold).finalAmount());
    }

    @Test
    void shouldValidateDiscountRateAndMinimumAmount() {
        assertThrows(IllegalArgumentException.class, () -> new DiscountStage(new BigDecimal("-0.01")));
        assertThrows(IllegalArgumentException.class, () -> new DiscountStage(new BigDecimal("1.01")));
        assertThrows(IllegalArgumentException.class, () ->
                new DiscountStage(new BigDecimal("0.10"), new BigDecimal("-1")));
    }
}
