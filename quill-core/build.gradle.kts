plugins {
    id("quill.kotlin")
    id("quill.test")
    id("quill.publish")
}

dependencies {
    implementation(libs.snakeyaml.engine)

    testImplementation(project(":quill-testkit"))
}
