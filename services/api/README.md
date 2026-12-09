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
./gradlew build   # compile, test and package every module
./gradlew test    # tests only
./gradlew :core:test --tests '*RunIdTest'   # one test class
```

## Build layout

| Path                                  | Purpose                                                             |
| ------------------------------------- | ------------------------------------------------------------------- |
| `settings.gradle.kts`                 | The modules, and where dependencies come from (Maven Central only)  |
| `gradle/libs.versions.toml`           | Every dependency version, in one place                              |
| `build-logic/`                        | Shared build conventions (Java version, compiler flags, test setup) |
| `gradle.properties`                   | Build switches: no JDK downloads, caching                           |
| `gradle/gradle-daemon-jvm.properties` | The JDK that runs Gradle itself                                     |
