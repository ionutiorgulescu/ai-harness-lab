# Architecture Decision Records

Short records of significant decisions: the context, the decision, and its consequences.
Format: [Michael Nygard's ADR template](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions). New ADRs copy [`template.md`](template.md); superseded ADRs are kept and marked.

| #                                             | Decision                                                       | Status                                                                      |
| --------------------------------------------- | -------------------------------------------------------------- | --------------------------------------------------------------------------- |
| [0001](0001-framework-free-harness-core.md)   | Framework-free harness core                                    | Superseded by [0008](0008-service-split.md)                                 |
| [0002](0002-step-level-durable-execution.md)  | One loop step per queue job (BullMQ)                           | Superseded by [0008](0008-service-split.md)                                 |
| [0003](0003-local-models-via-ollama.md)       | Local models via Ollama on the host                            | Accepted                                                                    |
| [0004](0004-market-data-snapshot.md)          | Market data as a local snapshot (yahoo-finance2)               | Accepted; fetching on demand added by [0020](0020-market-data-on-demand.md) |
| [0005](0005-drizzle-orm.md)                   | Drizzle for persistence                                        | Superseded by [0009](0009-persistence-flyway-jdbcclient.md)                 |
| [0006](0006-localstack-for-serverless.md)     | LocalStack for Lambda and SQS                                  | Accepted                                                                    |
| [0007](0007-model-roles.md)                   | Model roles: fast default, large model for evals only          | Accepted                                                                    |
| [0008](0008-service-split.md)                 | Service split: Java control plane, Python model gateway        | Accepted                                                                    |
| [0009](0009-persistence-flyway-jdbcclient.md) | Persistence: Postgres with Flyway and Spring JdbcClient        | Accepted                                                                    |
| [0010](0010-contract-first-api.md)            | Contract-first HTTP API between Java and Python                | Accepted                                                                    |
| [0011](0011-python-gateway-stack.md)          | Python gateway stack: uv, FastAPI, Pydantic, httpx2            | Accepted                                                                    |
| [0012](0012-java-service-foundations.md)      | Java service foundations: Spring Boot only in `app`            | Accepted                                                                    |
| [0013](0013-run-queue-in-postgres.md)         | The run queue is a table in Postgres (`SKIP LOCKED`)           | Accepted                                                                    |
| [0014](0014-sandbox-for-agent-code.md)        | Sandbox: a locked-down Docker container per call               | Accepted                                                                    |
| [0015](0015-raw-generation-for-tool-calls.md) | Read Qwen3 tool calls from the raw output                      | Accepted                                                                    |
| [0016](0016-web-console-stack.md)             | Web console: React, Vite, a typed client from the API contract | Accepted                                                                    |
| [0017](0017-tool-call-policy.md)              | A policy checked before every tool call                        | Accepted                                                                    |
| [0018](0018-paper-account.md)                 | The paper account: orders on record, positions worked out      | Accepted                                                                    |
| [0019](0019-hide-runs.md)                     | Runs are hidden from the list, never deleted                   | Accepted                                                                    |
| [0020](0020-market-data-on-demand.md)         | Market data fetched when it is asked about                     | Accepted                                                                    |
