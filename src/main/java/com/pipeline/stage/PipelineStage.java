package com.pipeline.stage;

import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

public interface PipelineStage {
    ProcessingResult process(Transaction tx, StageChain next);
}
