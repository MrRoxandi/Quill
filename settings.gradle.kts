pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // The toolchain of the build is Java 21 (docs/SPEC.md §10); Gradle provisions it when missing.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "Quill"

include(
    "quill-core",
    "quill-expr",
    "quill-actions",
    "quill-testkit",
    "quill-architecture-tests",
    "quill-benchmarks",
)

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
