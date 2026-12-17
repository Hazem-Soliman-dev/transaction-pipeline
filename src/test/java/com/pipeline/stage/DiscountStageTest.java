package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("DiscountStage")
class DiscountStageTest {

    private static final Instant FIXED_TIME = Instant.parse("2026-12-17T10:00:00Z");

    private Transaction tx(String amount) {
        return new Transaction("TX-1", "ACC-1", amount != null ? new BigDecimal(amount) : null, "USD", FIXED_TIME);
    }

    private StageChain approveNext() {
        return t -> new ProcessingResult.Approved(t, t.amount());
    }

    @Test
    @DisplayName("applies percentage discount with HALF_UP rounding and preserves scale >= 2")
    void shouldApplyPercentageDiscountWithMonetaryRounding() {
        DiscountStage fivePercent = new DiscountStage(new BigDecimal("0.05"));
        DiscountStage tenPercent = new DiscountStage(new BigDecimal("0.10"));
        DiscountStage fiftyPercent = new DiscountStage(new BigDecimal("0.50"));

        ProcessingResult exact = fivePercent.process(tx("500.00"), approveNext());
        ProcessingResult rounded = fivePercent.process(tx("99.99"), approveNext());
        ProcessingResult halfUpTie = fiftyPercent.process(tx("0.05"), approveNext()); // 0.025 -> 0.03
        ProcessingResult wholeNumber = fivePercent.process(tx("10"), approveNext());
        ProcessingResult higherScale = tenPercent.process(tx("100.000"), approveNext());

        assertAll(
                () -> assertEquals(new BigDecimal("475.00"), assertInstanceOf(ProcessingResult.Approved.class, exact).finalAmount()),
                () -> assertEquals(new BigDecimal("94.99"), assertInstanceOf(ProcessingResult.Approved.class, rounded).finalAmount()),
                () -> assertEquals(new BigDecimal("0.03"), assertInstanceOf(ProcessingResult.Approved.class, halfUpTie).finalAmount()),
                () -> assertEquals(new BigDecimal("9.50"), assertInstanceOf(ProcessingResult.Approved.class, wholeNumber).finalAmount()),
                () -> assertEquals(new BigDecimal("90.000"), assertInstanceOf(ProcessingResult.Approved.class, higherScale).finalAmount())
        );
    }

    @Test
    @DisplayName("preserves transaction metadata and supports 0% and 100% boundary rates")
    void shouldHandleBoundaryRatesAndPreserveMetadata() {
        DiscountStage zeroRate = new DiscountStage(BigDecimal.ZERO);
        DiscountStage fullDiscount = new DiscountStage(BigDecimal.ONE);
        Transaction original = tx("42.5");

        ProcessingResult.Approved zeroResult = assertInstanceOf(
                ProcessingResult.Approved.class, zeroRate.process(original, approveNext()));
        ProcessingResult.Approved fullResult = assertInstanceOf(
                ProcessingResult.Approved.class, fullDiscount.process(original, approveNext()));

        assertSame(original, zeroResult.transaction());
        assertEquals(new BigDecimal("0.00"), fullResult.finalAmount());
        assertEquals("TX-1", fullResult.transaction().id());
        assertEquals("ACC-1", fullResult.transaction().accountId());
        assertEquals("USD", fullResult.transaction().currency());
        assertEquals(FIXED_TIME, fullResult.transaction().timestamp());
    }

    @Test
    @DisplayName("respects minimum amount threshold inclusively")
    void shouldRespectMinimumAmountThreshold() {
        DiscountStage stage = new DiscountStage(new BigDecimal("0.10"), new BigDecimal("100.00"));
        Transaction belowTx = tx("99.99");

        ProcessingResult.Approved belowThreshold = assertInstanceOf(
                ProcessingResult.Approved.class, stage.process(belowTx, approveNext()));
        ProcessingResult.Approved atThreshold = assertInstanceOf(
                ProcessingResult.Approved.class, stage.process(tx("100.00"), approveNext()));

        assertSame(belowTx, belowThreshold.transaction());
        assertEquals(new BigDecimal("99.99"), belowThreshold.finalAmount());
        assertEquals(new BigDecimal("90.00"), atThreshold.finalAmount());
    }

    @Test
    @DisplayName("rejects null transaction amount without invoking next stage")
    void shouldRejectNullAmount() {
        DiscountStage stage = new DiscountStage(new BigDecimal("0.10"));
        AtomicBoolean nextCalled = new AtomicBoolean(false);

        ProcessingResult result = stage.process(tx(null), t -> {
            nextCalled.set(true);
            return approveNext().proceed(t);
        });

        ProcessingResult.Rejected rejected = assertInstanceOf(ProcessingResult.Rejected.class, result);
        assertEquals("TX-1", rejected.transactionId());
        assertEquals("Transaction amount must not be null", rejected.reason());
        assertFalse(nextCalled.get());
    }

    @Test
    @DisplayName("validates constructor arguments and process parameters")
    void shouldValidateDiscountRateMinimumAmountAndNullParameters() {
        DiscountStage stage = new DiscountStage(new BigDecimal("0.10"));
        Transaction validTx = tx("50.00");

        assertAll(
                () -> assertThrows(NullPointerException.class, () -> new DiscountStage(null)),
                () -> assertThrows(NullPointerException.class, () -> new DiscountStage(BigDecimal.ZERO, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> new DiscountStage(new BigDecimal("-0.01"))),
                () -> assertThrows(IllegalArgumentException.class, () -> new DiscountStage(new BigDecimal("1.01"))),
                () -> assertThrows(IllegalArgumentException.class, () ->
                        new DiscountStage(new BigDecimal("0.10"), new BigDecimal("-1"))),
                () -> assertThrows(NullPointerException.class, () -> stage.process(null, approveNext())),
                () -> assertThrows(NullPointerException.class, () -> stage.process(validTx, null))
        );
    }
}
