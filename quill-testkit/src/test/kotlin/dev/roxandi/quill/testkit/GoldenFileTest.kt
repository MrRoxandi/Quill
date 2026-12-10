package dev.roxandi.quill.testkit

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Tag("L-03")
class GoldenFileTest {
    @TempDir
    lateinit var dir: Path

    private fun check(
        actual: String,
        update: Boolean = false,
    ) = GoldenFile.assertMatches("a/b.txt", actual, dir, update)

    @Test
    fun `no golden file — fails and writes nothing`() {
        val error = shouldThrow<AssertionError> { check("one\n") }

        error.message.orEmpty() shouldContain "golden.update"
        dir.resolve("a/b.txt").exists() shouldBe false
    }

    @Test
    fun `different text — fails at the first different line`() {
        check("one\ntwo\n", update = true)

        val error = shouldThrow<AssertionError> { check("one\n2\n") }

        error.message.orEmpty() shouldContain "line 2"
        dir.resolve("a/b.txt").readText() shouldBe "one\ntwo\n"
    }

    @Test
    fun `update flag — rewrites the file, then it matches`() {
        check("one\n", update = true)
        check("two\n", update = true)

        check("two\n")
        dir.resolve("a/b.txt").readText() shouldBe "two\n"
    }

    @Test
    fun `only line endings differ — matches`() {
        check("one\n", update = true)
        dir.resolve("a/b.txt").writeText("one\r\n")

        check("one\r\n")
        check("one\n")
    }
}
