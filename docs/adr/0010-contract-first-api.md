# 0010. Contract-first HTTP API between Java and Python

- **Status:** Accepted
- **Date:** 2026-12-08

## Context

The Java service calls the Python gateway on every agent step (ADR 0008). The two services
are written in different languages, so nothing checks at compile time that they agree on
request and response shapes. Disagreements would surface as runtime errors in the middle of
a run.

Options considered:

1. **Code-first:** FastAPI generates an OpenAPI document from the Python code; Java follows
   it. Easy to start, but the contract becomes whatever Python happens to emit, and an
   innocent refactor in Python can break Java.
2. **gRPC with Protocol Buffers.** Strong contracts and streaming, but binary traffic is hard
   to inspect with everyday tools, and Ollama and the rest of the stack are JSON anyway.
3. **Contract-first OpenAPI:** a hand-written specification is the source of truth, and both
   sides are checked against it.

## Decision

Option 3.

- **`contracts/ai-gateway.openapi.yaml`** (OpenAPI 3.1) is written and reviewed first; code
  follows it. Changing the contract is a deliberate, visible change in a pull request.
- **Java:** the client is generated from the specification at build time, so a contract
  change that Java doesn't handle fails compilation.
- **Python:** request and response models are Pydantic classes; conformance is tested with
  Schemathesis, which generates requests from the specification and validates every
  response against it.
- **Versioning:** endpoints live under `/v1`. Within a version, changes are additive only
  (new optional fields, new endpoints); a breaking change means `/v2`.
- **Errors:** RFC 9457 problem details (`application/problem+json`) with a stable `type` per
  error, so Java can react to e.g. "model unavailable" differently from "invalid tool call".
- **Tracing:** W3C `traceparent` and a run ID header on every request.
- The same rule already applies to data files: `contracts/market-snapshot.schema.json`
  is generated from the TypeScript schema and checked by a drift test.

## Consequences

- Each side can be built and tested alone against the contract, using a fake on the other
  side.
- Mismatches show up in CI (a Java compile error or a failing Schemathesis check), not
  during a run.
- Writing the specification by hand is slower than letting FastAPI generate it, and the
  Pydantic models are kept in step with it by tests rather than by generation.
- HTTP/JSON is easy to debug: any request can be replayed with `curl`.
