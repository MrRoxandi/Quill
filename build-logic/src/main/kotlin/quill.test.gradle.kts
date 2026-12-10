import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import kotlinx.kover.gradle.plugin.dsl.KoverVerificationRulesConfig
import quill.build.CoverageConfig
import quill.build.Threshold

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlinx.kover")
}

val libs = the<VersionCatalogsExtension>().named("libs")

dependencies {
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testImplementation(libs.findLibrary("kotest-assertions").get())
    testImplementation(libs.findLibrary("kotest-property").get())
    testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

val goldenUpdate = providers.gradleProperty("golden.update").orNull.toBoolean()

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("golden.update", goldenUpdate)
    // An update run writes into the sources, so it must really run.
    if (goldenUpdate) {
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("golden files are being updated") { true }
    }
}

val coverage =
    CoverageConfig.parse(
        providers
            .fileContents(rootProject.layout.projectDirectory.file("gradle/coverage-thresholds.toml"))
            .asText
            .get(),
    )

fun KoverVerificationRulesConfig.atLeast(threshold: Threshold) {
    rule {
        minBound(threshold.line, CoverageUnit.LINE)
        minBound(threshold.branch, CoverageUnit.BRANCH)
    }
}

kover {
    reports {
        filters {
            excludes { classes(coverage.excludedClasses) }
        }
    }
}

if (project.name !in coverage.excludedModules) {
    val threshold = coverage.threshold(project.name)
    val packages = coverage.packageThresholds(project.name).entries.toList()

    if (packages.isEmpty()) {
        kover.reports.verify { atLeast(threshold) }
    } else {
        // Kover has no per-rule filters, so every package threshold gets its own report variant,
        // and the module threshold applies to the remaining classes. The total report stays complete.
        val slices =
            packages.mapIndexed { index, (pattern, packageThreshold) ->
                Triple("package$index", listOf(pattern) to true, packageThreshold)
            } + Triple("rest", packages.map { it.key } to false, threshold)

        slices.forEach { (variant, filter, variantThreshold) ->
            val (patterns, include) = filter
            kover.currentProject.createVariant(variant) { add("jvm") }
            kover.reports.variant(variant) {
                filtersAppend {
                    if (include) includes { packages(patterns) } else excludes { packages(patterns) }
                }
                verify { atLeast(variantThreshold) }
            }
        }
        tasks.matching { it.name == "koverVerify" }.configureEach {
            dependsOn(slices.map { (variant) -> "koverVerify" + variant.replaceFirstChar(Char::uppercase) })
        }
    }
}
