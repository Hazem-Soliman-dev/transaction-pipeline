package com.pipeline.observer;

import com.pipeline.model.ProcessingResult;

@FunctionalInterface
public interface TransactionListener {
    void onComplete(ProcessingResult result);
}
