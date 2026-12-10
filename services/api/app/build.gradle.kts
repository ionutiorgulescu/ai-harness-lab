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

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit)
    testImplementation(libs.wiremock)
}
