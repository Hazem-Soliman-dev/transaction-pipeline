package com.pipeline.model;

import java.math.BigDecimal;

public sealed interface ProcessingResult permits ProcessingResult.Approved, ProcessingResult.Rejected, ProcessingResult.Failed {
    record Approved(Transaction transaction, BigDecimal finalAmount) implements ProcessingResult {}
    record Rejected(String transactionId, String reason) implements ProcessingResult {}
    record Failed(String transactionId, Throwable error, boolean retryable) implements ProcessingResult {}
}
