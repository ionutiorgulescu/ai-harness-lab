// HTTP client for the Python model gateway, generated at build time from the contract
// (contracts/ai-gateway.openapi.yaml, ADR 0010). Generated code is not ours to style, so this
// module skips our conventions (formatting, Error Prone, NullAway, -Werror); the app module wraps
// it in an adapter that is held to all of them.
plugins {
    `java-library`
    alias(libs.plugins.openapi.generator)
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(libs.versions.java.get()) }
}

val contract = rootDir.resolve("../../contracts/ai-gateway.openapi.yaml")

openApiGenerate {
    generatorName = "java"
    library = "restclient" // Spring's RestClient: blocking, fits virtual threads
    inputSpec = contract
    outputDir = layout.buildDirectory.dir("generated/openapi")
    apiPackage = "lab.aiharness.gateway.client.api"
    modelPackage = "lab.aiharness.gateway.client.model"
    invokerPackage = "lab.aiharness.gateway.client"
    cleanupOutput = true
    configOptions = mapOf(
        "useJakartaEe" to "true",
        "useSpringBoot4" to "true", // Spring 7's RestClient
        "useJackson3" to "true", // Spring Boot 4's JSON library
        "useOneOfInterfaces" to "true", // Message becomes an interface its four kinds implement
        "useSealedOneOfInterfaces" to "true", // ... a sealed one, like core's Message
        "openApiNullable" to "false",
        "hideGenerationTimestamp" to "true",
        "sourceFolder" to "src/main/java",
    )
    // Only the code: no generated tests, docs, or build files.
    globalProperties = mapOf(
        "apis" to "",
        "models" to "",
        "supportingFiles" to "",
        "apiTests" to "false",
        "modelTests" to "false",
        "apiDocs" to "false",
        "modelDocs" to "false",
    )
}

sourceSets.main { java.srcDir(layout.buildDirectory.dir("generated/openapi/src/main/java")) }

tasks.compileJava {
    dependsOn(tasks.openApiGenerate)
    options.encoding = "UTF-8"
}

dependencies {
    // Versions from Spring Boot's BOM, the same ones app uses. `api`: app sees these types too.
    api(platform(libs.spring.boot.bom))
    api(libs.spring.web)
    api(libs.jackson.databind)
    compileOnly(libs.jakarta.annotation.api) // @Nonnull/@Nullable/@Generated in the generated code
}
