package com.pipeline.stage;

import com.pipeline.engine.RetryPolicy;
import com.pipeline.exception.PipelineException;
import com.pipeline.model.ProcessingResult;
import com.pipeline.model.Transaction;

import java.time.Duration;
import java.util.Objects;

/**
 * Decorator {@link PipelineStage} that retries transient ({@code retryable}) failures
 * according to a {@link RetryPolicy} without re-executing upstream stages.
 */
public class RetryingStage implements PipelineStage {

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final PipelineStage delegate;
    private final RetryPolicy retryPolicy;
    private final Sleeper sleeper;

    public RetryingStage(PipelineStage delegate, RetryPolicy retryPolicy) {
        this(delegate, retryPolicy, Thread::sleep);
    }

    RetryingStage(PipelineStage delegate, RetryPolicy retryPolicy, Sleeper sleeper) {
        this.delegate = Objects.requireNonNull(delegate, "Delegate stage must not be null");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "Retry policy must not be null");
        this.sleeper = Objects.requireNonNull(sleeper, "Sleeper must not be null");
    }

    @Override
    public ProcessingResult process(Transaction tx, StageChain next) {
        Objects.requireNonNull(tx, "Transaction must not be null");
        Objects.requireNonNull(next, "StageChain must not be null");

        if (!retryPolicy.hasRetries()) {
            return delegate.process(tx, next);
        }

        int maxAttempts = retryPolicy.maxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            boolean[] downstreamFailed = {false};
            StageChain trackedNext = downstreamTx -> {
                try {
                    ProcessingResult downstreamResult = next.proceed(downstreamTx);
                    if (downstreamResult instanceof ProcessingResult.Failed failed && failed.retryable()) {
                        downstreamFailed[0] = true;
                    }
                    return downstreamResult;
                } catch (RuntimeException | Error e) {
                    downstreamFailed[0] = true;
                    throw e;
                }
            };

            try {
                ProcessingResult result = delegate.process(tx, trackedNext);
                if (result instanceof ProcessingResult.Failed failed
                        && failed.retryable()
                        && !downstreamFailed[0]
                        && attempt < maxAttempts) {
                    if (!sleepBackoff(attempt)) {
                        return result;
                    }
                    continue;
                }
                return result;
            } catch (PipelineException e) {
                if (!e.isRetryable() || downstreamFailed[0] || attempt >= maxAttempts) {
                    throw e;
                }
                if (!sleepBackoff(attempt)) {
                    throw e;
                }
            }
        }

        throw new IllegalStateException("Unreachable retry loop termination");
    }

    private boolean sleepBackoff(int failedAttempt) {
        Duration delay = retryPolicy.delayForAttempt(failedAttempt);
        if (delay.compareTo(Duration.ZERO) <= 0) {
            return true;
        }
        try {
            sleeper.sleep(delay);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
