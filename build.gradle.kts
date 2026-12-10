plugins {
    id("quill.coverage")
    alias(libs.plugins.jmh) apply false
}

allprojects {
    group = "io.github.mrroxandi.quill"
    version = providers.gradleProperty("quillVersion").get()
}
