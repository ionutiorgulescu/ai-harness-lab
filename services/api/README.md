# api

Java control plane: runs agents, executes tools and enforces policy. It calls the Python
model gateway ([`services/ai`](../ai)) for every model step. See
[ADR 0008](../../docs/adr/0008-service-split.md) for its role and
[ADR 0012](../../docs/adr/0012-java-service-foundations.md) for how it is built.

| Module           | Contents                                                                      |
| ---------------- | ----------------------------------------------------------------------------- |
| `core`           | Agent loop, tool contract, policy: plain Java, no framework                   |
| `gateway-client` | HTTP client for the Python gateway, generated at build time from the contract |
| `app`            | Spring Boot: HTTP API, persistence, adapters (depends on core and the client) |

### Inside `core`

| Package        | Contents                                                                                                              |
| -------------- | --------------------------------------------------------------------------------------------------------------------- |
| `json`         | Immutable JSON values (`Json` and its six kinds) and a writer; parsing JSON text happens in `app`                     |
| `conversation` | `Message` (system, user, assistant, tool) and `ToolCall`, mirroring the gateway contract                              |
| `gateway`      | The `ModelGateway` port: request, reply, invalid tool calls, and failure kinds that say what is retryable             |
| `tool`         | The `Tool` contract: `ToolSpec` (name, description, JSON Schema), `ToolResult`, and a `Toolbox`                       |
| `prompt`       | `SystemPrompt`: versioned prompts in `resources/prompts/<name>-v<n>.md`, never edited once used                       |
| `loop`         | `AgentLoop` (ReAct): runs tool calls, feeds errors back as observations, stops at an answer or a limit (`LoopLimits`) |

Every type is a record or a sealed interface and checks its own rules when it is built, so an
invalid value can't exist (a tool name the gateway would reject fails at start-up, not on the
first model call).

## Prerequisites

JDK 25, installed locally:

```bash
brew install --cask temurin@25
```

The build finds it on its own, whatever `JAVA_HOME` says, and never downloads a JDK: without
JDK 25 it stops with "Cannot find a Java installation … matching languageVersion=25". Gradle
itself needs no install: `./gradlew` downloads the version pinned (with its checksum) in
[`gradle/wrapper/gradle-wrapper.properties`](gradle/wrapper/gradle-wrapper.properties).

## Commands

```bash
cd services/api
./gradlew check          # everything CI runs (also `pnpm java:check` from the root)
./gradlew spotlessApply  # format the code (like prettier --write)
./gradlew build          # check, then package every module
./gradlew :core:test --tests '*RunIdTest'   # one test class
./gradlew :app:bootRun   # start the service on http://127.0.0.1:8090
./gradlew :app:importMarketData              # load fixtures/data into Postgres (pnpm data:import)
./gradlew :app:importMarketData -Pdir=<folder>
./gradlew :app:endToEndTest                  # Java → Python gateway image (scripted) → Postgres
./gradlew :app:restartTest                   # kill -9 the service mid-run, restart, the run finishes once
./gradlew :app:sandboxTest                   # the sandbox runner against hostile code (needs Docker)
```

The service and the import need Postgres (`pnpm infra:up` from the root). The tests need
Docker instead: they start their own Postgres with [Testcontainers](https://testcontainers.com).

`bootRun` starts it with JDK 25 whatever `JAVA_HOME` says. The packaged jar
(`app/build/libs/app.jar`, from `build`) needs JDK 25's `java`:
`"$(/usr/libexec/java_home -v 25)/bin/java" -jar app/build/libs/app.jar`.

## Docker

```bash
docker build --build-context contracts=contracts -t api services/api
docker run --rm -p 127.0.0.1:8090:8090 \
  -e AI_GATEWAY_HOST=host.docker.internal api
```

The build compiles with every checker (tests run in CI's Java job, not in the image build)
and splits the jar into layers, libraries first: after a code-only change, a rebuild reuses
the dependency layers and takes seconds. The image runs Temurin 25's JRE as a non-root user,
logs JSON (`LOG_FORMAT=json`), sizes its heap from the container's memory limit, and has a
health check on `/actuator/health`. `docker stop` shuts it down gracefully: requests in
flight finish first.

## Running service

- **Health:** `GET /actuator/health`, plus `/liveness` and `/readiness` under it for container
  probes. Every other Actuator endpoint is off: they would expose configuration and the
  environment.
- **Virtual threads:** each request runs on its own virtual thread, so code that waits (on the
  gateway, the database) is written as plain blocking code and still scales.
- **Configuration:** [`application.yaml`](app/src/main/resources/application.yaml) reads the
  variables in the repository's [`.env.example`](../../.env.example): `API_HOST`, `API_PORT`,
  `LOG_LEVEL`, `LOG_FORMAT`, `AI_GATEWAY_HOST`, `AI_GATEWAY_PORT`, and the `POSTGRES_*` ones. Typed settings are records
  annotated `@ConfigurationProperties` and validated at start-up. An invalid value stops the
  service before it serves anything, naming the property, the value and where it came from.
- **Logs:** like the Python gateway, `LOG_FORMAT=auto` (the default) writes one JSON object per
  line ([Elastic Common Schema](https://www.elastic.co/docs/reference/ecs)) unless the output is
  a terminal; `json` and `console` force one or the other.

## Market data

Snapshot files (`fixtures/data/<SYMBOL>.json`, [ADR 0004](../../docs/adr/0004-market-data-snapshot.md))
are loaded into Postgres by
[`MarketDataImporter`](app/src/main/java/lab/aiharness/app/marketdata/MarketDataImporter.java):

1. **Check:** each file against [`market-snapshot.schema.json`](../../contracts/market-snapshot.schema.json),
   the schema the TypeScript snapshot script writes with (Java's ajv:
   [networknt json-schema-validator](https://github.com/networknt/json-schema-validator)). A file
   that fails is reported with JSON Pointers to each problem (`/prices/bars/1/date: ...`) and
   skipped; the others still load, and the command exits with an error.
2. **Store:** one transaction per ticker deletes its old rows and inserts the new ones, so
   importing again gives the same tables.

The tables come from Flyway migrations in
[`db/migration`](app/src/main/resources/db/migration), applied at start-up (ADR 0009): versioned,
forward-only SQL files, never edited once applied. Amounts are `numeric` and `BigDecimal` all
the way from the file, so a return computed in SQL keeps every digit.

| Table                  | One row per                                      |
| ---------------------- | ------------------------------------------------ |
| `securities`           | ticker: profile, last quote, key stats (`jsonb`) |
| `daily_prices`         | ticker and trading day (`adj_close` for returns) |
| `dividends`, `splits`  | ticker and date                                  |
| `financial_statements` | ticker, annual or quarterly, period end          |
| `news`                 | ticker and article                               |

## Runs

`POST /runs` asks the research agent a question. It answers `202 Accepted` at once, with the
queued run and a `Location: /runs/{id}` header; a background worker does the work, one piece
(a model call or a tool call) at a time, and saves the run after each piece.

```bash
curl -si localhost:8090/runs -H 'Content-Type: application/json' \
  -d '{"question": "What was AAPL'"'"'s total return in 2023?"}'   # 202, {"id": "…", "status": "queued", …}
curl -s localhost:8090/runs/<id>                                   # until status is no longer queued or running
```

```json
{"id": "…", "status": "answered", "outcome": "answered", "answer": "…",
 "steps": [{"number": 1, "model": "qwen3:8b", "content": "", "finishReason": "TOOL_CALLS",
            "toolCalls": [{"tool": "get_prices", "arguments": {…}, "status": "SUCCEEDED",
                           "observation": "{…}", "elapsedMs": 9}], "usage": {…}}, …],
 "usage": {"promptTokens": 3120, "completionTokens": 210}}
```

| Endpoint                       | Does                                                                      |
| ------------------------------ | ------------------------------------------------------------------------- |
| `POST /runs`                   | Queues a question: `202`. A blank or over-long question is a `400`        |
| `GET /runs/{id}`               | The run as it stands: status, answer once there is one, every step so far |
| `GET /runs/{id}/events`        | What happened, in order (below)                                           |
| `GET /runs/{id}/events/stream` | The same, live, as Server-Sent Events; closes after the run's last event  |
| `POST /runs/{id}/cancel`       | Stops a queued or running run: `200`; one that has finished is a `409`    |

**Idempotency keys.** Send `Idempotency-Key: <any string up to 255 characters>` with
`POST /runs`, and a retry of the same request (after a timeout, say) returns the run it already
started, with `Idempotent-Replayed: true`, instead of starting another. The same key with a
different question is a `422`. Tool calls have keys too: the run's id and the model's call id,
the same on every try. A run resumed after a crash may run a call again (the process died before
its result was saved); a tool with side effects uses the key to act once.

**Live events.** Each event's SSE `id` is its sequence number. A client that reconnects sends the
last one it saw as `Last-Event-ID` and gets exactly what it missed, even from a new process after
a restart (`EventSource` in a browser does this on its own). The stream reads the events table,
so it sees what any worker in any process saved.

`status` is `queued`, `running`, `answered`, `stopped` (a limit was hit, `harness.agent.*`:
steps, token budget, time, repeated calls; `stopReason` says which), `failed` (a piece kept
failing, a bug in our code; the log has the details) or `cancelled`. Errors are problem
responses; an unknown id is a 404.

Events are `run.created`, then `model.replied` and `tool.finished` for each piece, then
`run.finished` (or `run.cancelled`, `run.failed`). They carry figures only (step, tokens,
times, statuses), never what the model or a tool said, and the database refuses to change or
delete them.

**The queue** ([ADR 0013](../../docs/adr/0013-run-queue-in-postgres.md)) is the `run_jobs`
table, written in the same transaction as the run's state. A worker claims a due job with
`SKIP LOCKED`, holds it on a lease that a heartbeat extends while the model works, and saves the
piece together with the run's next job. If the process dies, the lease runs out and another
worker (or this service after a restart) carries on from the last saved piece; a piece that
keeps failing fails the run after `harness.worker.max-attempts` tries. Settings are under
`harness.worker` in [application.yaml](app/src/main/resources/application.yaml).

**Demo: kill it mid-run.** With Postgres, Ollama (qwen3:8b) and the gateway (`pnpm ai:serve`)
running, start the service from its jar (on Java 25) with a short lease, so a dead process's
runs are picked up after 15 s instead of a minute:

```bash
./gradlew :app:bootJar
java -jar app/build/libs/app.jar --harness.worker.lease=15s --harness.worker.heartbeat=5s
curl -s localhost:8090/runs -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d '{"question": "What was KO'"'"'s maximum drawdown in 2022, and how volatile was it?"}'
curl -sN localhost:8090/runs/<id>/events/stream      # in a second terminal
```

Kill the service (`kill -9 <pid>`) once a `model.replied` event has arrived, start it again, and
reconnect with `curl -sN -H 'Last-Event-ID: <last id seen>' …/events/stream`. On 2026-12-10:
events 1 to 3 (`run.created`, the model asking for `get_risk_stats`, the tool's result) arrived
before the kill, during the second model call; the new process took the run over when the lease
ran out, the reconnected stream sent events 4 and 5, and the run was `answered` (KO's 2022
maximum drawdown −16.66%, volatility 19.68%) with the first reply and the tool call kept, not
redone. Sending the original `POST` again returned the same run, `Idempotent-Replayed: true`.

**Tests.** [`RunQueueTest`](app/src/test/java/lab/aiharness/app/runs/RunQueueTest.java) checks
the job table's SQL (eight workers claiming twenty jobs at once never get the same one);
[`RunServiceTest`](app/src/test/java/lab/aiharness/app/runs/RunServiceTest.java) plays the
workers itself to kill one mid-run, fail a piece every try, and cancel during a model call;
[`RunWorkerTest`](app/src/test/java/lab/aiharness/app/runs/RunWorkerTest.java) runs ten runs
through two real workers.
[`RestartTest`](app/src/test/java/lab/aiharness/app/restart/RestartTest.java) is the demo,
automated: it starts the service as its own process with a test tool that records a trade
(standing in for paper trading), kills it with SIGKILL while the "broker" is slow, starts a new
process, and checks that the run finishes, the model's saved reply isn't asked for again, the
trade is recorded once (the rerun call sees its key and says so), and a client following the
stream across both processes sees every event exactly once. Workers are off in every other test, since Spring keeps test contexts
alive and workers in one would take another's jobs.
[`RunControllerTest`](app/src/test/java/lab/aiharness/app/runs/RunControllerTest.java)
replaces the gateway with a scripted model in the same JVM.
[`EndToEndTest`](app/src/test/java/lab/aiharness/app/runs/EndToEndTest.java) replaces nothing
on the Java side: it runs the Python gateway's real image in scripted mode
([`AI_PROVIDER=fake`](../ai/README.md)) and checks that a valid call reaches Postgres, a
repaired argument (`"limit": "1"` → `1`) is executed, and a call missing an argument is
rejected by Python and fed back to the model. It has its own Gradle task and CI job because
it builds a Docker image.

## Tools

The research agent's tools ([`app/.../tools`](app/src/main/java/lab/aiharness/app/tools)) implement
core's `Tool` contract: eight read-only ones over the market-data tables, and `run_python`
over the sandbox.

| Tool             | Arguments                           | Returns                                             |
| ---------------- | ----------------------------------- | --------------------------------------------------- |
| `list_tickers`   |                                     | Symbol, name, type and sector of every ticker       |
| `get_profile`    | `symbol`                            | Name, sector, industry, country, employees, summary |
| `get_quote`      | `symbol`                            | Last price, previous close, time of the quote       |
| `get_key_stats`  | `symbol`                            | Valuation and profitability figures                 |
| `get_prices`     | `symbol`, `from`, `to`              | A summary (returns, high, low) and bars             |
| `get_risk_stats` | `symbol`, `from`, `to`              | Max drawdown, volatility, best and worst day        |
| `get_financials` | `symbol`, `period`                  | Statements, newest first; missing lines left out    |
| `get_news`       | `symbol`, `limit` (1–10, default 5) | Headlines, labelled as untrusted third-party text   |
| `run_python`     | `code`                              | What the code printed, run in the sandbox           |

- **Computed, not left to the model.** `get_prices` returns the price change and the total
  return (dividends included, from `adj_close`) instead of asking the model to do arithmetic
  over hundreds of numbers. A period is measured from the last close before `from`, so
  2023-01-01 to 2023-12-31 is the whole of 2023. Bars are daily up to 3 months, weekly up to
  2 years, monthly beyond, so a result stays a few KB.
- **Common figures are tools, not code.** `get_risk_stats` computes the maximum drawdown
  (with the peak, the trough and the recovery date), annualized volatility and the best and
  worst day, on the same path as `get_prices`. Asked for NVDA's 2022 drawdown, qwen3:8b
  writing its own pandas got it right 1 time in 3; with the tool, 3 in 3. `run_python` is for
  what no tool computes (correlations, comparisons, moving averages).
- **`run_python` answers in a way the model can act on.** What the code printed comes back as
  a result; a traceback (its last lines), a time or memory limit, code that printed nothing,
  or a sandbox that is down comes back as a failure that says what to change.
- **Mistakes are answers.** An unknown ticker, an impossible date or `from` after `to` comes
  back as a failure that says how to fix it (`Unknown ticker 'APPL'. Call list_tickers…`). The
  agent loop feeds it to the model like any result. Only a bug throws.
- **Shown to read.** Prices are rounded to cents for display; every calculation uses the
  stored value.

## Sandbox

[`app/.../sandbox`](app/src/main/java/lab/aiharness/app/sandbox) runs a piece of Python in a
fresh container from the sandbox image ([`services/sandbox`](../sandbox)), one per call, and
reports how it went: exit code, stdout, stderr, and whether it timed out, ran out of memory or
printed more than the limit. Why a container, and what each lock stops:
[ADR 0014](../../docs/adr/0014-sandbox-for-agent-code.md).

| Piece           | Does                                                                                                                             |
| --------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| `DockerEngine`  | Six Docker Engine API calls over docker-java's transport (the Unix socket); builds the container's configuration with every lock |
| `SandboxRunner` | Create, attach, start, wait (kill at the time limit), and always remove                                                          |
| `Execution`     | The result. A crash, a timeout or a memory kill is a value the agent reads, not an exception                                     |

- **Locks are code, limits are settings.** No network, read-only filesystem, user 10001, no
  capabilities, `no-new-privileges` and no log file are fixed in `DockerEngine.createBody`. Time,
  memory, CPU, processes and output size are `harness.sandbox.*` in `application.yaml`.
- **Data at `/data`, read-only.** `MarketDataFiles` exports the market data as CSV (one
  `prices/SYMBOL.csv` per ticker, `securities`, `dividends`, `splits`, `financials`, and a
  `README.md` describing the columns; no news). `SandboxData` copies it into a Docker volume
  named after a hash of the content, through a container that is never started, and every run
  mounts it read-only. Before each run one query checks whether the data changed; only then is
  it exported again (into a new volume, so a running sandbox never sees half the files). The
  sandbox asks a `SandboxFiles` port for the files, like the agent loop asks `ModelGateway`.
- **Output is read live, never stored.** The runner attaches before starting the container and
  keeps the first 10 KB of stdout and of stderr, dropping the rest as it arrives. Docker writes
  no log file, so a flood can't fill the disk.
- **Docker is found, not assumed:** `harness.sandbox.docker-host`, then `DOCKER_HOST`, then
  Docker Desktop's `~/.docker/run/docker.sock`, then `/var/run/docker.sock`. Nothing connects
  at start-up: without Docker the service still starts, and a sandbox call says Docker is not
  reachable.
- **Tested with hostile code.** `./gradlew :app:sandboxTest` builds the image and runs an
  endless loop, a fork bomb, a memory hog, network calls, `rmtree` on the image's files, a
  look for the Docker socket and secrets, and a million lines of output. Each is contained and
  reported, and no container is left behind. Its own CI job, because it needs Docker.

## Calling the model gateway

`core` only knows the `ModelGateway` port. `app` implements it in
[`HttpModelGateway`](app/src/main/java/lab/aiharness/app/gateway/HttpModelGateway.java), on top
of the client that [openapi-generator](https://openapi-generator.tech) writes from
[`contracts/ai-gateway.openapi.yaml`](../../contracts/ai-gateway.openapi.yaml) on every build
(like generating a typed fetch client from an OpenAPI file in TypeScript). The generated code
is never committed and isn't held to our gates; the adapter around it is.

- **Mapping:** [`WireMapping`](app/src/main/java/lab/aiharness/app/gateway/WireMapping.java)
  turns core's types into the contract's and back. A contract change that breaks it is a
  compile error, not a runtime surprise.
- **Failures:** the problem response's `type` (`urn:ai-gateway:problem:<slug>`, RFC 9457)
  picks the `ModelGatewayException` kind; a response that isn't a problem is judged by its
  HTTP status; a refused connection is `GATEWAY_UNREACHABLE`, a call slower than
  `harness.gateway.timeout` is `MODEL_TIMEOUT`.
- **Retries:** only failures that come back quickly (gateway unreachable, model unavailable),
  `harness.gateway.retries` times, waiting `retry-backoff` and doubling it each time. A timeout
  is never retried: it has already used the whole time limit.
- **Tests:** [`HttpModelGatewayTest`](app/src/test/java/lab/aiharness/app/gateway/HttpModelGatewayTest.java)
  runs the adapter over real HTTP against [WireMock](https://wiremock.org), a fake gateway
  (like `nock` or `msw`).

## Quality gates

All run inside `./gradlew check`, configured once in
[`build-logic`](build-logic/src/main/kotlin/harness.java-conventions.gradle.kts) for every module.
Any finding fails the build: compiler warnings are errors (`-Werror`).

| Gate                                         | Catches                                                 | TypeScript equivalent      |
| -------------------------------------------- | ------------------------------------------------------- | -------------------------- |
| Spotless + palantir-java-format              | Unformatted code                                        | Prettier                   |
| [Error Prone](https://errorprone.info)       | Bug patterns at compile time, e.g. `==` between strings | ESLint                     |
| [NullAway](https://github.com/uber/NullAway) | Possible `null` where a value is required               | `strictNullChecks`         |
| [ArchUnit](https://www.archunit.org) tests   | Broken module boundaries and house rules                | `eslint-plugin-boundaries` |

**Core stays plain Java.** `core` may use only the JDK, JSpecify and itself. Two guards
enforce it: a build rule in [`core/build.gradle.kts`](core/build.gradle.kts) fails as soon as
any Spring library would reach `core` (even through another library), and
[`CoreArchitectureTest`](core/src/test/java/lab/aiharness/core/CoreArchitectureTest.java)
checks what the compiled code actually uses. In `app`,
[`AppArchitectureTest`](app/src/test/java/lab/aiharness/app/AppArchitectureTest.java) requires
constructor injection, validated record settings, and logging through the logger.

**Null safety.** In our packages every type is non-null by default. A value that may be
absent is marked with JSpecify's `@Nullable` (`org.jspecify.annotations.Nullable`), and
NullAway checks every use at compile time, like `T | null` in TypeScript. Tests are exempt,
so they can pass `null` to check the guards. The generated client makes no promises, so
NullAway treats its values as possibly `null` and the adapter checks the ones it needs.

## Build layout

| Path                                  | Purpose                                                             |
| ------------------------------------- | ------------------------------------------------------------------- |
| `settings.gradle.kts`                 | The modules, and where dependencies come from (Maven Central only)  |
| `build.gradle.kts`                    | Declares the modules' plugins once, so they share one class loader  |
| `gradle/libs.versions.toml`           | Every dependency version, in one place                              |
| `build-logic/`                        | Shared build conventions (Java version, compiler flags, test setup) |
| `gradle.properties`                   | Build switches: no JDK downloads, caching                           |
| `gradle/gradle-daemon-jvm.properties` | The JDK that runs Gradle itself                                     |
