// Applied by every Java module: `plugins { id("harness.java-conventions") }`.
// One place for how we compile and test, like a shared tsconfig + vitest config.

import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("com.diffplug.spotless") // formatting (like Prettier)
    id("net.ltgt.errorprone") // bug patterns and null checks inside javac (like ESLint + strictNullChecks)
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
    options.errorprone {
        disableWarningsInGeneratedCode = true
        // NullAway: in our packages every type is non-null unless marked @Nullable (JSpecify),
        // checked at compile time. Like TypeScript's strictNullChecks, where `T | null` is
        // explicit. Tests are exempt: they pass nulls on purpose to check the guards.
        check("NullAway", if (name.contains("Test")) CheckSeverity.OFF else CheckSeverity.ERROR)
        option("NullAway:AnnotatedPackages", "lab.aiharness")
        // The generated gateway client makes no null promises: our code must check its values.
        option("NullAway:UnannotatedSubPackages", "lab.aiharness.gateway.client")
    }
}

// `./gradlew spotlessApply` formats (prettier --write); `check` fails on unformatted code.
spotless {
    java {
        target("src/*/java/**/*.java")
        palantirJavaFormat(libs.findVersion("palantir-java-format").get().requiredVersion)
        formatAnnotations() // type annotations next to the type: `@Nullable String`
    }
}

dependencies {
    errorprone(lib("errorprone-core"))
    errorprone(lib("nullaway"))
    implementation(lib("jspecify")) // @Nullable, the only null annotation we use

    testImplementation(platform(lib("junit-bom")))
    testImplementation(lib("junit-jupiter"))
    testImplementation(lib("assertj-core"))
    testRuntimeOnly(lib("junit-platform-launcher"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
