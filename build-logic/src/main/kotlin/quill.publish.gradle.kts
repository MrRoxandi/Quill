plugins {
    `java-library`
    id("com.vanniktech.maven.publish")
}

// Maven Central through the Central Portal. Credentials and the signing key come from
// ORG_GRADLE_PROJECT_mavenCentralUsername, ..._mavenCentralPassword, ..._signingInMemoryKey and
// ..._signingInMemoryKeyPassword; publishToMavenLocal needs none of them.
mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    // Signed when the key is present (the release workflow); local and CI builds publish unsigned.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
    pom {
        name.set(project.name)
        description.set("A module of Quill, the configuration and DSL library for Kotlin plugins.")
        inceptionYear.set("2026")
        url.set("https://github.com/MrRoxandi/Quill")
        licenses {
            license {
                name.set("GPL-3.0-or-later")
                url.set("https://www.gnu.org/licenses/gpl-3.0.html")
            }
        }
        developers {
            developer {
                id.set("MrRoxandi")
                name.set("Roxandi")
                url.set("https://github.com/MrRoxandi")
            }
        }
        scm {
            url.set("https://github.com/MrRoxandi/Quill")
            connection.set("scm:git:https://github.com/MrRoxandi/Quill.git")
            developerConnection.set("scm:git:ssh://git@github.com/MrRoxandi/Quill.git")
        }
    }
}

publishing {
    repositories {
        maven("https://maven.pkg.github.com/MrRoxandi/Quill") {
            name = "GitHubPackages"
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull
                password = providers.environmentVariable("GITHUB_TOKEN").orNull
            }
        }
    }
}
