package com.pipeline.engine;

import com.pipeline.exception.PipelineException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;
import com.pipeline.observer.TransactionListener;
import com.pipeline.stage.PipelineStage;
import com.pipeline.stage.RetryingStage;
import com.pipeline.stage.StageChain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class TransactionPipeline {

    private final List<PipelineStage> stages;
    private final List<TransactionListener> listeners;

    private TransactionPipeline(List<PipelineStage> stages, List<TransactionListener> listeners) {
        this.stages = List.copyOf(stages);
        this.listeners = List.copyOf(listeners);
    }

    public ProcessingResult execute(Transaction tx) {
        Objects.requireNonNull(tx, "Transaction must not be null");

        ProcessingResult result;
        try {
            StageChain chain = buildChain(0);
            result = chain.proceed(tx);
        } catch (PipelineException e) {
            result = new ProcessingResult.Failed(tx.id(), e, e.isRetryable());
        } catch (Exception e) {
            result = new ProcessingResult.Failed(tx.id(), e, false);
        }

        notifyListeners(result);
        return result;
    }

    public List<ProcessingResult> executeBatch(List<? extends Transaction> transactions) {
        Objects.requireNonNull(transactions, "Transactions list must not be null");

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ProcessingResult>> futures = transactions.stream()
                    .map(tx -> executor.submit(() -> execute(tx)))
                    .toList();

            List<ProcessingResult> results = new ArrayList<>(futures.size());
            for (Future<ProcessingResult> future : futures) {
                results.add(future.get());
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Batch execution interrupted", e);
        } catch (ExecutionException e) {
            throw new RuntimeException("Unexpected error during batch execution", e.getCause());
        }
    }

    private StageChain buildChain(int index) {
        if (index >= stages.size()) {
            return tx -> new ProcessingResult.Approved(tx, tx.amount());
        }
        PipelineStage currentStage = stages.get(index);
        StageChain nextChain = buildChain(index + 1);
        return tx -> currentStage.process(tx, nextChain);
    }

    private void notifyListeners(ProcessingResult result) {
        for (TransactionListener listener : listeners) {
            try {
                listener.onComplete(result);
            } catch (Exception e) {
                System.err.println("Listener failed: " + e.getMessage());
            }
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final List<PipelineStage> stages = new ArrayList<>();
        private final List<TransactionListener> listeners = new ArrayList<>();
        private RetryPolicy defaultRetryPolicy = RetryPolicy.none();

        public Builder addStage(PipelineStage stage) {
            stages.add(Objects.requireNonNull(stage, "Stage must not be null"));
            return this;
        }

        public Builder addStage(PipelineStage stage, RetryPolicy retryPolicy) {
            Objects.requireNonNull(stage, "Stage must not be null");
            Objects.requireNonNull(retryPolicy, "Retry policy must not be null");
            if (stage instanceof RetryingStage) {
                throw new IllegalArgumentException("Stage is already wrapped in a RetryingStage");
            }
            stages.add(new RetryingStage(stage, retryPolicy));
            return this;
        }

        public Builder retryPolicy(RetryPolicy retryPolicy) {
            this.defaultRetryPolicy = Objects.requireNonNull(retryPolicy, "Retry policy must not be null");
            return this;
        }

        public Builder addListener(TransactionListener listener) {
            listeners.add(Objects.requireNonNull(listener, "Listener must not be null"));
            return this;
        }

        public TransactionPipeline build() {
            List<PipelineStage> resolvedStages = defaultRetryPolicy.hasRetries()
                    ? stages.stream()
                            .map(stage -> stage instanceof RetryingStage
                                    ? stage
                                    : (PipelineStage) new RetryingStage(stage, defaultRetryPolicy))
                            .toList()
                    : stages;
            return new TransactionPipeline(resolvedStages, listeners);
        }
    }
}