plugins {
    id("quill.kotlin")
    id("quill.test")
    alias(libs.plugins.jmh)
}

dependencies {
    jmhImplementation(project(":quill-core"))
    jmhImplementation(project(":quill-expr"))
    jmhImplementation(project(":quill-actions"))
}

// Benchmarks are not published, so they have no API to keep compatible.
extensions.configure<kotlinx.validation.ApiValidationExtension> {
    validationDisabled = true
}

jmh {
    warmupIterations.set(5)
    iterations.set(5)
    fork.set(1)
    resultFormat.set("JSON")
    resultsFile.set(layout.buildDirectory.file("results/jmh/results.json"))
}
