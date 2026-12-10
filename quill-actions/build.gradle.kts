plugins {
    id("quill.kotlin")
    id("quill.test")
    id("quill.publish")
}

dependencies {
    api(project(":quill-core"))
    api(project(":quill-expr"))

    testImplementation(project(":quill-testkit"))
}
