plugins {
    id("quill.kotlin")
    id("quill.test")
}

// The rules read the sources, the specification and the contribution rules of the repository;
// without these inputs a violation would not re-run the cached test.
tasks.test {
    inputs
        .files(
            rootProject.fileTree(rootDir) {
                include("quill-*/src/**/*.kt", "quill-*/src/**/*.java")
            },
            rootProject.file("docs/SPEC.md"),
            rootProject.file("docs/TESTING.md"),
        ).withPathSensitivity(PathSensitivity.RELATIVE)
}
