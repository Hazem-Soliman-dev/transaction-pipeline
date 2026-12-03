package com.pipeline.model;

import java.math.BigDecimal;
import java.time.Instant;

public record Transaction(
        String id,
        String accountId,
        BigDecimal amount,
        String currency,
        Instant timestamp
) {}
