plugins {
    id("quill.kotlin")
    id("quill.test")
    id("quill.publish")
}

dependencies {
    api(project(":quill-core"))
    implementation(project(":quill-expr"))
}
