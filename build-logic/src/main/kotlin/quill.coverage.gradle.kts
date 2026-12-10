// Root project only: checks that every module is tested and runs the tests of build-logic itself.
import quill.build.CoverageConfig

plugins {
    base
}

val checkCoverageConfig =
    tasks.register("checkCoverageConfig") {
        group = "verification"
        description = "Fails if a module has no tests or coverage-thresholds.toml names an unknown module."
        val config = providers.fileContents(layout.projectDirectory.file("gradle/coverage-thresholds.toml")).asText
        val modules = subprojects.associate { it.name to it.projectDir }
        doLast {
            val problems = CoverageConfig.parse(config.get()).problems(modules)
            if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
        }
    }

tasks.check {
    dependsOn(checkCoverageConfig, gradle.includedBuild("build-logic").task(":test"))
}
