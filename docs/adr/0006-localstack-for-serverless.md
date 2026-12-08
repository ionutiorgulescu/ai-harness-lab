# 0006. LocalStack for Lambda and SQS

- **Status:** Accepted
- **Date:** 2026-12-02 (proposed), 2026-12-08 (accepted after the licensing check)

## Context

The project should exercise serverless patterns — a tool running as a Lambda function and runs
triggered by SQS messages — while staying fully local. Only block 5.1 depends on this; everything
else runs without it.

The licensing check in block 1.1 (step 8) found that LocalStack's terms changed in 2026:

- Since release 2026.3.0 (March 2026) the open-source community image was merged into the main
  image, and **every start needs an auth token** tied to a LocalStack account.
- The free **Hobby** plan covers Lambda, SQS and CloudWatch Logs, but is for **non-commercial use
  only**. This repo is a personal learning project, so it qualifies.
- The `localstack/localstack` GitHub repository is archived; development continues in the
  closed-source product.

## Options considered

1. **LocalStack, Hobby plan.** Real AWS APIs and event shapes; needs a free account and token.
2. **Open-source stack:** ElasticMQ (SQS-compatible) + the AWS Lambda base image with its Runtime
   Interface Emulator + a custom poller that turns queue messages into invocations. No account,
   but the SQS → Lambda event source mapping, retries and Lambda logs would be code we write and
   maintain, and a homemade mapping teaches less about how AWS really behaves.
3. **Drop serverless:** run `compute_indicators` in the Docker sandbox and use the main queue for
   triggers. Simplest, but loses the cross-runtime pattern the plan wants to practise.

## Decision

Use **LocalStack on the Hobby plan** (option 1), pinned to `localstack/localstack:2026.11`, with
`SERVICES=lambda,sqs,logs`, started only under the `serverless` Compose profile.

Tools stay behind the `ToolExecutor` interface, so if the terms change again the Lambda backend
can be replaced by option 2 without touching the agent loop.

Verified on 2026-12-08 against a running container: SQS send/receive/delete, Lambda deploy and
invoke (Python 3.13 runtime, ~0.5 s cold start), and an SQS → Lambda event source mapping that
delivered and drained the message.

## Consequences

- Real AWS SDK calls and event shapes, so the pattern transfers to AWS.
- Anyone cloning the repo needs their own free LocalStack account and must put
  `LOCALSTACK_AUTH_TOKEN` in `.env`. Without it, everything except block 5.1 still works.
- The token is a secret: it lives only in the gitignored `.env`, never in Compose files or CI.
- The image ships no `curl`, so the Compose healthcheck uses LocalStack's own Python interpreter.
- Lambda functions run in sibling containers through the host's Docker socket; the first invoke
  pulls the AWS Python runtime image.
- Extra memory use alongside the model; the `serverless` profile keeps it off by default.

## Sources

- LocalStack pricing and plans: <https://localstack.cloud/pricing>
- Archived community repository: <https://github.com/localstack/localstack>
