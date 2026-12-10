plugins {
    `kotlin-dsl`
}

dependencies {
    // Gradle plugin ids from the catalog, turned into their marker artifacts.
    listOf(libs.plugins.kotlin.jvm, libs.plugins.kover, libs.plugins.ktlint, libs.plugins.detekt, libs.plugins.binaryCompatibility).forEach {
        val plugin = it.get()
        implementation("${plugin.pluginId}:${plugin.pluginId}.gradle.plugin:${plugin.version}")
    }
    implementation("com.vanniktech:gradle-maven-publish-plugin:${libs.versions.mavenPublish.get()}")
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
