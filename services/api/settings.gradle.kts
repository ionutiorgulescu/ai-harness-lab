// The Java control plane (ADR 0008): one Gradle build, two modules.
//   core: the agent loop, tools, policy; plain Java, no framework (ADR 0001)
//   app:  Spring Boot; HTTP, persistence, adapters (block 3.1.3)
rootProject.name = "api"

pluginManagement {
    includeBuild("build-logic") // our shared build conventions, like a shared eslint config package
}

dependencyResolutionManagement {
    // Every dependency comes from Maven Central, declared here once; modules can't add others.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { mavenCentral() }
}

include("core", "gateway-client", "app")
