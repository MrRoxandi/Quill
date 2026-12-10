plugins {
    id("quill.kotlin")
    id("quill.test")
    alias(libs.plugins.jmh)
}

// Benchmarks are not published, so they have no API to keep compatible.
extensions.configure<kotlinx.validation.ApiValidationExtension> {
    validationDisabled = true
}

jmh {
    warmupIterations.set(3)
    iterations.set(3)
    fork.set(1)
}
