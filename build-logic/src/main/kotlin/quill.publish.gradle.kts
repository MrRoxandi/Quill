plugins {
    `java-library`
    `maven-publish`
}

java {
    withSourcesJar()
    withJavadocJar()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name.set(project.name)
                description.set("A module of Quill, the configuration and DSL library for Kotlin plugins.")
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
                    }
                }
                scm {
                    url.set("https://github.com/MrRoxandi/Quill")
                    connection.set("scm:git:https://github.com/MrRoxandi/Quill.git")
                }
            }
        }
    }
    repositories {
        // Maven Central needs the Central Portal and a signing key; until then the release goes here.
        maven("https://maven.pkg.github.com/MrRoxandi/Quill") {
            name = "GitHubPackages"
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull
                password = providers.environmentVariable("GITHUB_TOKEN").orNull
            }
        }
    }
}
