# 0006. LocalStack for Lambda and SQS

- **Status:** Proposed — licensing to be verified in block 1.1
- **Date:** 2026-12-02

## Context

The project should exercise serverless patterns — tools running as Lambda functions and event-triggered runs via SQS — while staying fully local.

## Decision

Use **LocalStack** for Lambda and SQS. Tools run behind a `ToolExecutor` interface (`in-process | docker-sandbox | lambda`), so the Lambda backend is swappable.

If LocalStack's current terms block free local use, fall back to a small "function runner" container that implements the Lambda handler contract, plus BullMQ in place of SQS.

## Consequences

- Real AWS SDK calls and event shapes, so the pattern transfers to AWS.
- Extra memory use alongside models; LocalStack is started only when needed.
