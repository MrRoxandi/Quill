package dev.roxandi.quill.testkit

import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Compares text with a file kept in the sources; `./gradlew test -Pgolden.update=true` rewrites the files. */
public object GoldenFile {
    /**
     * Fails unless the golden file [name] holds [actual].
     *
     * @param dir the golden directory, relative to the module under test by default
     * @param update rewrites the file instead of comparing; the build sets it from `-Pgolden.update=true`
     */
    public fun assertMatches(
        name: String,
        actual: String,
        dir: Path = Path("src/test/resources/golden"),
        update: Boolean = System.getProperty("golden.update").toBoolean(),
    ) {
        val file = dir.resolve(name)
        val text = actual.replace("\r\n", "\n")
        if (update) {
            file.createParentDirectories().writeText(text)
            return
        }
        val hint = "run the tests with -Pgolden.update=true to write it"
        if (!file.exists()) throw AssertionError("golden file $file does not exist, $hint")
        val expected = file.readText().replace("\r\n", "\n")
        if (expected != text) {
            val old = expected.split('\n')
            val new = text.split('\n')
            val line = (0..maxOf(old.size, new.size)).first { old.getOrNull(it) != new.getOrNull(it) }
            throw AssertionError(
                "$file differs at line ${line + 1}, $hint\n" +
                    "expected: ${old.getOrNull(line)}\n" +
                    "  actual: ${new.getOrNull(line)}",
            )
        }
    }
}
