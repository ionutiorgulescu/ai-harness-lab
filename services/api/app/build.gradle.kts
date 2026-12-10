// The Spring Boot application. Depends on core; core never depends on it.
plugins {
    id("harness.java-conventions")
    alias(libs.plugins.spring.boot) // bootRun, and an executable jar (bootJar)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":gateway-client")) // generated from the contract

    implementation(platform(libs.spring.boot.bom)) // one place sets every Spring version
    implementation(libs.spring.boot.starter.webmvc) // HTTP server (Tomcat) + Spring MVC
    implementation(libs.spring.boot.starter.actuator) // /actuator/health
    implementation(libs.spring.boot.starter.validation) // Bean Validation, used on configuration
    implementation(libs.spring.boot.starter.jdbc) // JdbcClient (ADR 0009)
    implementation(libs.spring.boot.starter.flyway) // migrations, applied at start-up
    implementation(libs.flyway.database.postgresql)
    implementation(libs.json.schema.validator) // snapshot files are checked before import
    implementation(libs.docker.java.transport) // the sandbox runner talks to Docker (ADR 0014)
    compileOnly(libs.immutables.annotations) // only so javac can read the transport's classes
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit)
    testImplementation(libs.jackson.dataformat.yaml) // the API contract is YAML
    testImplementation(libs.wiremock)
    testImplementation(libs.spring.boot.testcontainers) // @ServiceConnection: the app connects to the container
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
}

// The snapshot schema is part of the app: the importer validates every file against it.
tasks.processResources {
    from(rootDir.resolve("../../contracts/market-snapshot.schema.json")) { into("contracts") }
}

// The API contract: the controller tests check every response against it (ApiContract).
tasks.processTestResources {
    from(rootDir.resolve("../../contracts/api.openapi.yaml")) { into("contracts") }
}

// ./gradlew :app:importMarketData [-Pdir=<folder>]: loads snapshot files into Postgres, then exits.
tasks.register<JavaExec>("importMarketData") {
    group = "application"
    description = "Imports market-data snapshot files (default: fixtures/data) into Postgres."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "lab.aiharness.app.ApiApplication"
    val dir = providers.gradleProperty("dir").orElse(rootDir.resolve("../../fixtures/data").normalize().path)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf("--spring.main.web-application-type=none", "--harness.market-data.import=${dir.get()}")
    })
}

// End-to-end tests (tagged "e2e"): this service against the real Python gateway image, which
// plays a script instead of calling a model. Slower (a Docker image build), so not in `check`:
// ./gradlew :app:endToEndTest
tasks.test { useJUnitPlatform { excludeTags("e2e", "sandbox", "restart") } }

// Background run workers off in every test: Spring keeps test contexts alive, and workers in one
// would take jobs queued by another. Tests that need them turn them on and close their context.
tasks.withType<Test>().configureEach { systemProperty("harness.worker.enabled", "false") }

val gatewayImage = "ai-gateway:e2e"
val buildGatewayImage = tasks.register<Exec>("buildGatewayImage") {
    description = "Builds the Python gateway's image (services/ai) for the end-to-end tests."
    // docker build, not Testcontainers' builder: the Dockerfile needs BuildKit (RUN --mount).
    commandLine("docker", "build", "--quiet", "--tag", gatewayImage, rootDir.resolve("../ai").normalize().path)
}

tasks.register<Test>("endToEndTest") {
    group = "verification"
    description = "Runs the e2e tests: Java to the Python gateway (scripted) to Postgres."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("e2e") }
    dependsOn(buildGatewayImage)
    systemProperty("harness.e2e.gateway-image", gatewayImage)
    outputs.upToDateWhen { false } // the image may have changed even when this module hasn't
}

// The restart test (tagged "restart"): the service as its own process, killed with SIGKILL mid-run
// and started again; the run must finish with its side effect done once. Starts JVMs and builds
// the gateway image, so not in `check`: ./gradlew :app:restartTest
tasks.register<Test>("restartTest") {
    group = "verification"
    description = "Kills the service mid-run, restarts it, and checks that the run finishes once."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("restart") }
    dependsOn(buildGatewayImage)
    systemProperty("harness.e2e.gateway-image", gatewayImage)
    val processClasspath = sourceSets.test.get().runtimeClasspath // the started service's classpath
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dharness.restart.classpath=" + processClasspath.asPath)
    })
    outputs.upToDateWhen { false }
}

// Sandbox tests (tagged "sandbox"): the runner against real Docker and the sandbox image, with
// code that tries to break out. Needs Docker, so not in `check`: ./gradlew :app:sandboxTest
val sandboxImage = "sandbox:test"
val buildSandboxImage = tasks.register<Exec>("buildSandboxImage") {
    description = "Builds the sandbox image (services/sandbox) for the sandbox tests."
    commandLine("docker", "build", "--quiet", "--tag", sandboxImage, rootDir.resolve("../sandbox").normalize().path)
}

tasks.register<Test>("sandboxTest") {
    group = "verification"
    description = "Runs the sandbox tests: hostile code against real Docker and the sandbox image."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("sandbox") }
    dependsOn(buildSandboxImage)
    systemProperty("harness.sandbox.test-image", sandboxImage)
    outputs.upToDateWhen { false } // the image may have changed even when this module hasn't
}
