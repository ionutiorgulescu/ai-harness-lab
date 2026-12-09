// A small build of its own that compiles our convention plugins (Gradle's "included build").
rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
