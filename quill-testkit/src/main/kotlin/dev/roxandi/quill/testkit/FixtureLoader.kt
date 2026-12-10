package dev.roxandi.quill.testkit

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

private val YAML_EXTENSIONS = setOf("yml", "yaml")

/**
 * The YAML examples of `docs/examples`, the files the manual is written against. They live in the repository, so the
 * tests of every module read the same text; [root] is relative to the module under test.
 *
 * shortcut: a consumer outside this repository copies the examples into its own resources instead.
 */
public object FixtureLoader {
    /** The `docs/examples` folder of the repository. */
    public val root: Path = Path("../docs/examples")

    /** Every example by its path relative to [root], such as `things/box.yml`, to its text. */
    public fun all(): Map<String, String> {
        check(root.isDirectory()) { "$root is not a directory: run the tests from the module folder" }
        return Files.walk(root).use { paths ->
            paths
                .filter { it.isRegularFile() && it.extension.lowercase() in YAML_EXTENSIONS }
                .toList()
                .sorted()
                .associate { root.relativize(it).invariantSeparatorsPathString to it.readText() }
        }
    }

    /** The text of the example at [path] relative to [root], such as `things/box.yml`. */
    public fun text(path: String): String = root.resolve(path).readText()
}
