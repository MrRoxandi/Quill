plugins {
    id("quill.coverage")
    alias(libs.plugins.jmh) apply false
}

// JitPack builds a tag on request and serves it as com.github.MrRoxandi.Quill:<module>:<tag>.
val jitpack = providers.environmentVariable("JITPACK").isPresent

allprojects {
    group = if (jitpack) "com.github.MrRoxandi.Quill" else "io.github.mrroxandi.quill"
    version =
        providers
            .environmentVariable("VERSION")
            .filter { jitpack }
            .orElse(providers.gradleProperty("quillVersion"))
            .get()
}
