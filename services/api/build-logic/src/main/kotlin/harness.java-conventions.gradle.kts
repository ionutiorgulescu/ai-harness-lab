// Applied by every Java module: `plugins { id("harness.java-conventions") }`.
// One place for how we compile and test, like a shared tsconfig + vitest config.

plugins {
    java
}

val libs = versionCatalogs.named("libs")
fun lib(alias: String) = libs.findLibrary(alias).get()

java {
    // Compile and test with exactly this Java version, found on the machine (see
    // gradle.properties: never downloaded). Like `.nvmrc`, but enforced by the build.
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.findVersion("java").get().requiredVersion)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror")) // every warning fails the build
    options.release = java.toolchain.languageVersion.get().asInt()
}

dependencies {
    testImplementation(platform(lib("junit-bom")))
    testImplementation(lib("junit-jupiter"))
    testImplementation(lib("assertj-core"))
    testRuntimeOnly(lib("junit-platform-launcher"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
