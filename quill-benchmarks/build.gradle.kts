plugins {
    id("quill.kotlin")
    id("quill.test")
    alias(libs.plugins.jmh)
}

jmh {
    warmupIterations.set(3)
    iterations.set(3)
    fork.set(1)
}
