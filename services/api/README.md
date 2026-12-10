# api

Java control plane: runs agents, executes tools and enforces policy. It calls the Python
model gateway ([`services/ai`](../ai)) for every model step. See
[ADR 0008](../../docs/adr/0008-service-split.md) for its role and
[ADR 0012](../../docs/adr/0012-java-service-foundations.md) for how it is built.

| Module | Contents                                                       |
| ------ | -------------------------------------------------------------- |
| `core` | Agent loop, tool contract, policy: plain Java, no framework    |
| `app`  | Spring Boot: HTTP API, persistence, adapters (depends on core) |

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
```

`bootRun` starts it with JDK 25 whatever `JAVA_HOME` says. The packaged jar
(`app/build/libs/app.jar`, from `build`) needs JDK 25's `java`:
`"$(/usr/libexec/java_home -v 25)/bin/java" -jar app/build/libs/app.jar`.

## Docker

```bash
docker build -t api services/api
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
  `LOG_LEVEL`, `LOG_FORMAT`, `AI_GATEWAY_HOST`, `AI_GATEWAY_PORT`. Typed settings are records
  annotated `@ConfigurationProperties` and validated at start-up. An invalid value stops the
  service before it serves anything, naming the property, the value and where it came from.
- **Logs:** like the Python gateway, `LOG_FORMAT=auto` (the default) writes one JSON object per
  line ([Elastic Common Schema](https://www.elastic.co/docs/reference/ecs)) unless the output is
  a terminal; `json` and `console` force one or the other.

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
so they can pass `null` to check the guards.

## Build layout

| Path                                  | Purpose                                                             |
| ------------------------------------- | ------------------------------------------------------------------- |
| `settings.gradle.kts`                 | The modules, and where dependencies come from (Maven Central only)  |
| `build.gradle.kts`                    | Declares the modules' plugins once, so they share one class loader  |
| `gradle/libs.versions.toml`           | Every dependency version, in one place                              |
| `build-logic/`                        | Shared build conventions (Java version, compiler flags, test setup) |
| `gradle.properties`                   | Build switches: no JDK downloads, caching                           |
| `gradle/gradle-daemon-jvm.properties` | The JDK that runs Gradle itself                                     |
