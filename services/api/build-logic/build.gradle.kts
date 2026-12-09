plugins {
    `kotlin-dsl` // lets src/main/kotlin/*.gradle.kts files become plugins
}

dependencies {
    // Third-party plugins our conventions apply, so modules don't list them one by one.
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.errorprone.gradle.plugin)
}
