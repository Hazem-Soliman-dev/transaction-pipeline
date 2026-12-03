![Java CI](https://github.com/Hazem-Soliman-dev/transaction-pipeline/actions/workflows/ci.yml/badge.svg)

# Extensible Rule-Based Transaction Pipeline

A lightweight, zero-framework Java 21+ transaction processing engine built to demonstrate clean software architecture, SOLID principles, and modern concurrency.

## Architecture & Design Patterns

The pipeline processes immutable transactions through a configurable chain of stages, decoupling business rules, execution flow, and side effects.

```text
Transaction -> [Validation] -> [Fraud Check] -> [Discount] -> [Execution] -> ProcessingResult
                                                                                   │
                                                                                   ▼
                                                                          [Audit / Observers]
```

* **Chain of Responsibility (`stage`):** Each `PipelineStage` processes a transaction and decides whether to short-circuit (reject) or delegate to `StageChain.proceed()`.
* **Strategy & Functional Interfaces (`rule`):** Validation and business rules are pluggable via `@FunctionalInterface` (`TransactionRule`), supporting both dedicated classes and inline lambdas.
* **Observer (`observer`):** Decouples post-processing side effects (logging, auditing, alerts) via `TransactionListener`.
* **Builder (`engine`):** Fluent API for assembling immutable pipeline instances.
* **Modern Java (21+):** Uses `record` for immutable DTOs, `sealed interface` for exhaustive result handling (`Approved`, `Rejected`, `Failed`), and **Virtual Threads** for high-throughput batch processing.

## Tech Stack
* **Java 21** (Records, Sealed Classes, Virtual Threads, Pattern Matching)
* **Maven** (Build & Dependency Management)
* **JUnit 5** (Unit Testing)

## Quick Example

```java
TransactionPipeline pipeline = TransactionPipeline.builder()
    .addStage(new ValidationStage(List.of(
        tx -> tx.amount().compareTo(BigDecimal.ZERO) <= 0
            ? Optional.of("Amount must be positive")
            : Optional.empty(),
        new DailyLimitRule(new BigDecimal("10000"))
    )))
    .addStage(new FraudCheckStage())
    .addStage(new DiscountStage(new BigDecimal("0.05")))
    .addStage(new ExecutionStage())
    .addListener(result -> System.out.println("[AUDIT] " + result))
    .build();

ProcessingResult result = pipeline.execute(transaction);
```

## Getting Started

```bash
# Clone the repository
git clone [https://github.com/Hazem-Soliman-dev/transaction-pipeline.git](https://github.com/Hazem-Soliman-dev/transaction-pipeline.git)
cd transaction-pipeline

# Build and run tests
mvn clean test
```

## Roadmap
- [x] Core architecture & interfaces
- [x] Pipeline execution engine & Virtual Threads batching
- [ ] Concrete stages & business rules (`Validation`, `Fraud`, `Discount`)
- [ ] Retry mechanism for transient (`retryable`) failures
- [ ] Comprehensive JUnit 5 test suite