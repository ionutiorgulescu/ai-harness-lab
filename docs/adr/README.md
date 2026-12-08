# Architecture Decision Records

Short records of significant decisions: the context, the decision, and its consequences.
Format: [Michael Nygard's ADR template](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions). New ADRs copy [`template.md`](template.md); superseded ADRs are kept and marked.

| #                                            | Decision                                              | Status                                   |
| -------------------------------------------- | ----------------------------------------------------- | ---------------------------------------- |
| [0001](0001-framework-free-harness-core.md)  | Framework-free harness core                           | Accepted                                 |
| [0002](0002-step-level-durable-execution.md) | One loop step per queue job (BullMQ)                  | Accepted                                 |
| [0003](0003-local-models-via-ollama.md)      | Local models via Ollama on the host                   | Accepted                                 |
| [0004](0004-market-data-snapshot.md)         | Market data as a local snapshot (yahoo-finance2)      | Accepted                                 |
| [0005](0005-drizzle-orm.md)                  | Drizzle for persistence                               | Accepted                                 |
| [0006](0006-localstack-for-serverless.md)    | LocalStack for Lambda and SQS                         | Proposed — verify licensing in block 1.1 |
| [0007](0007-model-roles.md)                  | Model roles: fast default, large model for evals only | Accepted                                 |
