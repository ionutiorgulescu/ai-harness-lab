// The Spring Boot application (block 3.1.3). Depends on core; core never depends on it.
plugins {
    id("harness.java-conventions")
}

dependencies {
    implementation(project(":core"))
}
