// Root project: no code of its own. Declaring the modules' plugins here (apply false) loads them
// once, in one class loader shared by every module. Without it, Spotless's shared build service
// breaks as soon as one module (app) applies a plugin the others don't (Spring Boot).
plugins {
    id("harness.java-conventions") apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.openapi.generator) apply false
}
