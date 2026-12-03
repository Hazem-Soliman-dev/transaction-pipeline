package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

@FunctionalInterface
public interface StageChain {
    ProcessingResult proceed(Transaction tx);
}
