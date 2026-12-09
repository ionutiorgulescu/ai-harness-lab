# 0012. Java service foundations: Java 25, Spring Boot only in `app`, checked builds

- **Status:** Accepted
- **Date:** 2026-12-09

## Context

The Java service (ADR 0008) runs the agent loop, executes tools and enforces policy. It is
long-running and security-critical, and most of its time is spent waiting: on the model
gateway, the database and the queue. Its build is the first line of defence for code quality.

Choices to make:

1. **Runtime model.** Spring WebFlux (reactive, like Node's event loop: every call returns a
   `Mono`/`Flux`) or Spring MVC (blocking, one thread per request).
2. **Where the framework lives.** Spring everywhere, or only at the edges.
3. **Build tool and checks.** Maven or Gradle; which checks fail the build.
4. **The JDK.** Downloaded by the build (Gradle toolchains) or installed by the developer.

## Decision

- **Java 25 (LTS) and Spring Boot 4.2, with Spring MVC on virtual threads.** Each request runs
  on a virtual thread, which costs about as much as a Promise, so waiting code is written as
  plain blocking code and still scales to thousands of concurrent calls. WebFlux would give
  the same throughput with much harder code to read, debug and test.
- **Two modules.** `core` holds the agent loop, the tool contract and policy as plain Java,
  with no framework; `app` holds Spring Boot: HTTP, configuration, persistence and adapters,
  and depends on `core`. The loop can then be unit-tested without starting Spring, and
  framework upgrades never touch it. Two guards keep `core` free of frameworks:
  - a Gradle rule in `core/build.gradle.kts` fails the build if any `org.springframework`
    library would be resolved for `core`, even transitively;
  - ArchUnit tests check the compiled classes: `core` uses only the JDK, JSpecify and itself;
    `app` uses constructor injection, validated record configuration and the logger (never
    `System.out`).
- **Gradle 9 with the Kotlin DSL.** Shared settings live in one convention plugin
  (`build-logic`), versions in one catalog (`gradle/libs.versions.toml`), and the wrapper is
  pinned by checksum. Builds use the configuration cache and the build cache.
- **Checks that fail the build:** compiler warnings (`-Xlint:all -Werror`), Error Prone (bug
  patterns), NullAway with JSpecify (non-null by default), Spotless with palantir-java-format,
  and the architecture rules above.
- **Configuration fails fast.** Settings are `@ConfigurationProperties` records validated at
  start-up; an invalid value stops the service before it serves anything.
- **The JDK is installed locally** (`brew install --cask temurin@25`); toolchain downloads are
  off, so the build never fetches a JDK from the network.

## Consequences

- Agent loop code reads top to bottom with ordinary `try`/`catch`, and its tests run in
  milliseconds without a Spring context.
- Adding a library to `core` is a deliberate change: the build or an architecture test fails
  until the rule or the decision changes.
- Strict checks slow the first draft of new code: Error Prone or NullAway findings must be
  fixed (or suppressed with a reason) before anything compiles.
- Virtual threads have limits to watch: code that holds a lock while blocking, or calls native
  code, pins the carrier thread. JDK 24+ removed most `synchronized` pinning, and the JDK's
  `jdk.VirtualThreadPinned` event reports what remains.
- Developers must install JDK 25 themselves; the README says how.
