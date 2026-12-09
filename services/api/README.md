# api

Java control plane: runs agents, executes tools and enforces policy. It calls the Python
model gateway ([`services/ai`](../ai)) for every model step. See
[ADR 0008](../../docs/adr/0008-service-split.md) for its role.

| Module | Contents                                                       |
| ------ | -------------------------------------------------------------- |
| `core` | Agent loop, tool contract, policy: plain Java, no framework    |
| `app`  | Spring Boot: HTTP API, persistence, adapters (depends on core) |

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
./gradlew check          # everything CI runs: format check, compile with checkers, tests
./gradlew spotlessApply  # format the code (like prettier --write)
./gradlew build          # check, then package every module
./gradlew :core:test --tests '*RunIdTest'   # one test class
```

## Quality gates

All run inside `./gradlew check`, configured once in
[`build-logic`](build-logic/src/main/kotlin/harness.java-conventions.gradle.kts) for every module.
Any finding fails the build: compiler warnings are errors (`-Werror`).

| Gate                                         | Catches                                                 | TypeScript equivalent |
| -------------------------------------------- | ------------------------------------------------------- | --------------------- |
| Spotless + palantir-java-format              | Unformatted code                                        | Prettier              |
| [Error Prone](https://errorprone.info)       | Bug patterns at compile time, e.g. `==` between strings | ESLint                |
| [NullAway](https://github.com/uber/NullAway) | Possible `null` where a value is required               | `strictNullChecks`    |

**Null safety.** In our packages every type is non-null by default. A value that may be
absent is marked with JSpecify's `@Nullable` (`org.jspecify.annotations.Nullable`), and
NullAway checks every use at compile time, like `T | null` in TypeScript. Tests are exempt,
so they can pass `null` to check the guards.

## Build layout

| Path                                  | Purpose                                                             |
| ------------------------------------- | ------------------------------------------------------------------- |
| `settings.gradle.kts`                 | The modules, and where dependencies come from (Maven Central only)  |
| `gradle/libs.versions.toml`           | Every dependency version, in one place                              |
| `build-logic/`                        | Shared build conventions (Java version, compiler flags, test setup) |
| `gradle.properties`                   | Build switches: no JDK downloads, caching                           |
| `gradle/gradle-daemon-jvm.properties` | The JDK that runs Gradle itself                                     |
