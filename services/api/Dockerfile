# syntax=docker/dockerfile:1

# Java API image. Build from the repository root:
#   docker build --build-context contracts=contracts -t api services/api
#
# The gateway client is generated from contracts/, which is outside this folder: the named
# build context hands over just that folder instead of making the whole repository the context.
#
# Base images are pinned by digest (a tag can be moved); Dependabot updates them. Both carry
# Eclipse Temurin 25.0.5.1, the JDK the build expects (gradle/gradle-daemon-jvm.properties).

# --- build: compile with every check and package the executable jar ---------------------
FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f AS build
# The repository's layout, so gateway-client finds the contract at ../../contracts as it does locally.
WORKDIR /repo/services/api

# The wrapper and build scripts first, in their own layer: Gradle and the dependencies are
# downloaded again only when these change, not on every code change.
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY build-logic ./build-logic
COPY core/build.gradle.kts ./core/
COPY gateway-client/build.gradle.kts ./gateway-client/
COPY app/build.gradle.kts ./app/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon --quiet :app:dependencies > /dev/null

# Then the code. Tests run in CI's Java job, not here; compiling still applies Error Prone
# and NullAway. The jar is then split into layers, from least to most often changed:
# libraries first, our code last.
COPY --from=contracts ai-gateway.openapi.yaml market-snapshot.schema.json /repo/contracts/
COPY core/src ./core/src
COPY app/src ./app/src
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon --quiet :app:bootJar \
    && java -Djarmode=tools -jar app/build/libs/app.jar extract --layers --destination /layers

# --- runtime: the JRE and the application layers, nothing else --------------------------
FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd AS runtime

RUN groupadd --system --gid 10001 api \
    && useradd --system --uid 10001 --gid api --no-create-home --shell /usr/sbin/nologin api

WORKDIR /app
# One COPY per layer: a code change rebuilds only the last, small layer.
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./

ENV LOG_FORMAT=json \
    API_HOST=0.0.0.0 \
    API_PORT=8090

USER api
EXPOSE 8090

# The JRE image has no curl or wget; bash's /dev/tcp sends a plain HTTP request instead of
# installing one more package.
HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=3 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${API_PORT} && printf 'GET /actuator/health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]

# Exec form: java is PID 1 and receives SIGTERM directly, so Spring shuts down gracefully.
# The heap is sized from the container's memory limit; out of memory stops the container
# (to be restarted) instead of leaving it half-broken.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
