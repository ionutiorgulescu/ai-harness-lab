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
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit)
    testImplementation(libs.wiremock)
    testImplementation(libs.spring.boot.testcontainers) // @ServiceConnection: the app connects to the container
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
}

// The snapshot schema is part of the app: the importer validates every file against it.
tasks.processResources {
    from(rootDir.resolve("../../contracts/market-snapshot.schema.json")) { into("contracts") }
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
