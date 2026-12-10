plugins {
    id("quill.kotlin")
    id("quill.test")
    id("quill.publish")
}

dependencies {
    api(project(":quill-core"))
    implementation(libs.commons.jexl3)

    testImplementation(project(":quill-testkit"))
}
