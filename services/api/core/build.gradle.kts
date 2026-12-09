// The agent loop, tools and policy: plain Java, no framework (ADR 0012). Two guards keep it so:
// this build rule (no Spring library can be resolved for core, not even transitively) and the
// ArchUnit test CoreArchitectureTest (core's code imports only the JDK, JSpecify and itself).
plugins {
    id("harness.java-conventions")
}

dependencies {
    testImplementation(libs.archunit)
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group.startsWith("org.springframework")) {
            throw GradleException(
                "core must stay framework-free (ADR 0012), but '$name' would bring in " +
                    "${requested.group}:${requested.name}. Put Spring code in the app module.",
            )
        }
    }
}
