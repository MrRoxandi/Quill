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
}
