package dev.roxandi.quill.core

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("L-03")
class SeededRandomTest {
    private fun RandomSource.draws() = List(5) { nextDouble() } + List(5) { nextInt(1000).toDouble() }

    @Test
    fun `one seed — one sequence, another seed — another one`() {
        SeededRandom(42).draws() shouldBe SeededRandom(42).draws()
        SeededRandom(42).draws() shouldNotBe SeededRandom(43).draws()
    }

    @Test
    fun `one seed and one key — one sequence of fork`() {
        SeededRandom(42).fork(7).draws() shouldBe SeededRandom(42).fork(7).draws()
    }

    @Test
    fun `fork — depends on the key and the seed, not on earlier draws`() {
        val used = SeededRandom(42).apply { draws() }

        used.fork(7).draws() shouldBe SeededRandom(42).fork(7).draws()
        used.fork(7).draws() shouldNotBe used.fork(8).draws()
        used.fork(7).draws() shouldNotBe SeededRandom(43).fork(7).draws()
        SeededRandom(42).fork(7).draws() shouldNotBe SeededRandom(42).draws()
    }

    @Test
    fun `draws — inside their bounds`() {
        val random = SeededRandom(42)

        repeat(100) {
            (random.nextInt(10) in 0 until 10) shouldBe true
            (random.nextDouble() in 0.0..1.0) shouldBe true
        }
    }
}
