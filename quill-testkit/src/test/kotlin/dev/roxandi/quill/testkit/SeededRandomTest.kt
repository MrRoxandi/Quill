package dev.roxandi.quill.testkit

import dev.roxandi.quill.core.RandomSource
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("L-03")
class SeededRandomTest {
    private fun RandomSource.draws() = List(5) { nextDouble() } + List(5) { nextInt(1000).toDouble() }

    @Test
    fun `one seed and one key — one sequence`() {
        SeededRandom(42).fork(1).draws() shouldBe SeededRandom(42).fork(1).draws()
    }

    @Test
    fun `sequence — pinned, so a changed algorithm breaks other golden files out loud`() {
        val values = SeededRandom(42).draws() + SeededRandom(42).fork(1).draws()

        GoldenFile.assertMatches("seeded-random.txt", values.joinToString("\n", postfix = "\n"))
    }
}
