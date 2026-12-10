plugins {
    id("quill.coverage")
    alias(libs.plugins.jmh) apply false
}

allprojects {
    group = "dev.roxandi.quill"
    version = providers.gradleProperty("quillVersion").get()
}
