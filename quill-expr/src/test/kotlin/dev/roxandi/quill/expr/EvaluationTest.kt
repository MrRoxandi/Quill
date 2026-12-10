package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.RandomSource
import dev.roxandi.quill.testkit.SeededRandom
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.milliseconds

private val VALUES: Map<String, Any?> =
    mapOf(
        "need(hunger)" to 0.8,
        "need(energy)" to 0.9,
        "night" to true,
        "phase" to "fear",
        "online" to 10,
        "light" to 7,
        "trust" to 0.8,
        "sheltered" to false,
        "drop.tier" to "gold",
        "drop.chance" to 0.4,
        "players_near(gold, 16.0)" to 3,
        "players_near(gold, 2.0)" to 3,
        "mark(#winter)" to true,
        "shout(hi)" to true,
    )

class EvaluationTest {
    private val compiling = Compiling()

    private fun check(
        source: String,
        values: Map<String, Any?> = VALUES,
    ): Boolean = compiling.condition(source)!!.test(FakeContext(values))

    private fun number(
        source: String,
        values: Map<String, Any?> = VALUES,
    ): Double = compiling.formula(source)!!.evaluate(FakeContext(values), -1.0)

    @Test
    @Tag("R-EXP-02")
    fun `names and operators — the expected values`() {
        listOf(
            "night & need(hunger) > 0.6",
            "phase in [fear, anger] & !sheltered",
            "drop.tier = gold & drop.chance < 0.5",
            "players_near(drop.tier, 16) = 3",
            "mark(#winter)",
            "online in 5t..15t",
            "(night ? 1 : 2) < 2",
            "online in [5, 10, 15]",
            "online % 3 = 1",
            "shout('hi')",
            "players_near(drop.tier, 16) > -1",
            "light eq 7 or light ne 8 or light lt 9 or light le 9 or light gt 1 or light ge 1",
        ).forEach { assertTrue(check(it), it) }
        assertFalse(check("night & need(energy) > 0.6 & sheltered"))
        assertFalse(check("phase = \"fear\" and not night"))
        assertFalse(check("phase != fear | sheltered"))
        assertFalse(check("online in 20..30"))
        assertFalse(check("online in 2..3"))
        assertEquals(1.6, number("need(hunger) * 2"), 1e-9)
        assertEquals(10.0 / 1200, number("online / 60s"), 1e-9)
        assertEquals(0.8, number("drop.chance * 2"), 1e-9)
        assertEquals(4.0, number("players_near(drop.tier, 2) + 1"), 1e-9)
        assertEquals(1.0, number("online % 3"), 1e-9)
        assertEquals(1.0, number("5 % 2"), 1e-9)
        assertEquals(1.8, number("(night ? 1 : 2) + trust"), 1e-9)
        assertEquals(-0.8, number("-trust"), 1e-9)
        assertEquals(1.0E30, number("1e30"), 1e-9)
        assertEquals(1.0E-7, number("0.0000001"), 1e-12)
        compiling.warnings.shouldBeEmpty()
    }

    @Test
    @Tag("R-EXP-02")
    fun `fields of an object variable — read by their declared names`() {
        val context = FakeContext(VALUES)
        compiling.condition("drop.tier = gold")!!.test(context) shouldBe true
        compiling.formula("drop.chance")!!.evaluate(context, -1.0) shouldBe 0.4
        context.asked shouldBe listOf("drop.tier", "drop.chance")
    }

    @Test
    @Tag("R-EXP-05")
    fun `a short-circuit — only what is needed is asked`() {
        val context = FakeContext(mapOf("night" to false))
        assertFalse(compiling.condition("night & sheltered")!!.test(context))
        context.asked shouldBe listOf("night")
    }

    @Test
    @Tag("R-EXP-02")
    fun `a value of a consumer class — read as a number, a flag or a text`() {
        val values =
            VALUES +
                mapOf(
                    "variant(n)" to "5",
                    "variant(bad)" to "x",
                    "variant(flag)" to true,
                    "variant(no)" to false,
                    "variant(t)" to "hi",
                    "variant(long)" to "a".repeat(2_000),
                    "variant(x)" to "calm",
                    "allow_if(true)" to true,
                )
        assertEquals(6.0, number("variant('n') + 1", values), 1e-9)
        assertEquals(6.0, number("variant('n') + 1", VALUES + ("variant(n)" to 5)), 1e-9)
        assertEquals(-1.0, number("variant('bad') + 1", values))
        assertEquals(-1.0, number("variant('no') + 1", values))
        assertTrue(check("variant('flag') & night", values))
        assertFalse(check("variant('no') & night", values))
        assertTrue(check("shout(variant('t'))", values))
        assertFalse(check("shout(variant('no'))", values))
        assertFalse(check("shout(variant('long'))", values))
        assertTrue(check("variant('x') = calm", values))
        assertTrue(check("variant('x') in [rest]", VALUES + ("variant(x)" to "rest")))
        assertTrue(check("allow_if(night)", values))
    }

    @Test
    @Tag("R-EXP-06")
    fun `many threads failing at once — one warning`() {
        val condition = compiling.condition("online = 3")!!
        val wrong = FakeContext(mapOf("online" to true))
        val pool = Executors.newFixedThreadPool(8)
        try {
            pool
                .invokeAll(
                    (0 until 8).map {
                        Callable {
                            repeat(50) { condition.test(wrong) }
                            true
                        }
                    },
                ).all { it.get() } shouldBe true
        } finally {
            pool.shutdown()
        }
        compiling.warnings.size shouldBe 1
    }

    @Test
    @Tag("R-EXP-06")
    fun `a failure without a message — named by its class`() {
        val silent =
            object : ExprContext {
                override val random: RandomSource = SeededRandom(1)

                override fun value(
                    name: String,
                    args: List<Any>,
                ): Any = throw IllegalStateException()
            }
        assertFalse(compiling.condition("sheltered")!!.test(silent))
        compiling.warnings.single().message shouldContain "IllegalStateException"
    }

    @Test
    @Tag("R-EXP-07")
    fun `random() — from the source of the context, a range draws once`() {
        val expected = SeededRandom(7)
        val first = expected.nextDouble()
        val second = expected.nextDouble()
        val context = FakeContext(random = SeededRandom(7))
        val formula = compiling.formula("random()")!!
        formula.evaluate(context, -1.0) shouldBe first
        formula.evaluate(context, -1.0) shouldBe second

        val range = compiling.condition("random() in $first..$first")!!
        assertTrue(range.test(FakeContext(random = SeededRandom(7))))
    }

    @Test
    @Tag("R-EXP-06")
    fun `a failed evaluation — the fallback and one warning a minute`() {
        val condition = compiling.condition("online = 3")!!
        val wrong = FakeContext(mapOf("online" to true))
        repeat(100) { assertFalse(condition.test(wrong)) }
        compiling.clock.advance(59_999.milliseconds)
        assertFalse(condition.test(wrong))
        compiling.warnings.size shouldBe 1
        val warning = compiling.warnings.single()
        warning.code shouldBe DiagnosticCode.EXPR_EVALUATION
        warning.pos shouldBe AT
        warning.message shouldContain "online = 3"
        warning.message shouldContain AT.toString()

        compiling.clock.advance(1.milliseconds)
        assertFalse(condition.test(wrong))
        compiling.warnings.size shouldBe 2
    }

    @Test
    @Tag("R-EXP-06")
    fun `a missing value, a wrong value and an overflow — failures too`() {
        assertFalse(check("!night", emptyMap()))
        assertFalse(check("online != 1", emptyMap()))
        assertFalse(check("night", mapOf("night" to 1)))
        assertEquals(-1.0, number("5 % light", mapOf("light" to 0)))
        assertEquals(-1.0, number("1e308 * 10"))
        assertEquals(-1.0, number("online", mapOf("online" to true)))
        assertEquals(-1.0, number("trust", mapOf("trust" to Double.NaN)))
        val broken =
            object : ExprContext {
                override val random: RandomSource = SeededRandom(1)

                override fun value(
                    name: String,
                    args: List<Any>,
                ): Any = error("the host failed")
            }
        assertFalse(compiling.condition("sheltered")!!.test(broken))
        compiling.warnings.last().message shouldContain "the host failed"
    }

    @Test
    @Tag("R-EXP-06")
    fun `a config with a line break — no line of its own in the log`() {
        val source =
            """
            online =
              3
            """.trimIndent()
        val condition = compiling.condition(source)!!
        assertFalse(condition.test(FakeContext(mapOf("online" to true))))
        assertTrue(
            compiling.warnings
                .single()
                .message
                .none { it.isISOControl() },
        )
    }

    @Test
    @Tag("R-EXP-05")
    fun `one expression and many threads — every context its own`() {
        val expression = compiling.formula("need(hunger) * 2 + (phase = calm ? trust : -trust)")!!
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks =
                (0 until 8).map { thread ->
                    Callable {
                        (0 until 125).all { i ->
                            val value = thread * 125 + i
                            val mood = if (thread % 2 == 0) "calm" else "fear"
                            val context =
                                FakeContext(mapOf("need(hunger)" to value, "phase" to mood, "trust" to thread))
                            val sign = if (thread % 2 == 0) 1 else -1
                            expression.evaluate(context, -1.0) == value * 2.0 + sign * thread
                        }
                    }
                }
            assertTrue(pool.invokeAll(tasks).all { it.get() })
        } finally {
            pool.shutdown()
        }
        compiling.warnings.shouldBeEmpty()
    }
}
