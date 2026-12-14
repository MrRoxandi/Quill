package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.testkit.GoldenFile
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

// The rows of R-EXP-01 with the JEXL they must give.
private val RULE_ROWS =
    listOf(
        "online = 10" to "online == 10",
        "night & sheltered" to "night && sheltered",
        "night | sheltered" to "night || sheltered",
        "trust in 0.2..0.5" to "(trust >= 0.2 && trust <= 0.5)",
        "trust between 0.2 and 0.5" to "(trust >= 0.2 && trust <= 0.5)",
        "phase in [rest, sleep]" to "phase =~ ['rest', 'sleep']",
        "phase == announced" to "phase == 'announced'",
        "online >= 30s" to "online >= 600",
        "online > 2m" to "online > 2400",
        "online > 1h30m" to "online > 108000",
        "mark(#winter)" to "mark(tag('winter'))",
        "online + 1 != 2 * 3" to "online + 1 != 2 * 3",
        "-online < 0" to "-online < 0",
        "night and not sheltered" to "night && !sheltered",
    )

private val CONDITIONS =
    listOf(
        "online = 10",
        "online == 10",
        "online eq 10",
        "online != 10",
        "online ne 10",
        "online < 10",
        "online lt 10",
        "online <= 10",
        "online le 10",
        "online > 10",
        "online gt 10",
        "online >= 10",
        "online ge 10",
        "night & sheltered",
        "night | sheltered",
        "night && sheltered",
        "night || sheltered",
        "night and sheltered",
        "night or sheltered",
        "not night",
        "!night",
        "night & !sheltered",
        "trust in 0.2..0.5",
        "trust between 0.2 and 0.5",
        "phase in [rest, sleep]",
        "phase == announced",
        "phase = announced",
        "phase != asleep",
        "phase = \"fear\"",
        "phase =~ [rest]",
        "phase !~ [rest, sleep]",
        "phase !~ [fear, anger] & night",
        "online in [1, 2, 3]",
        "online in 2..3",
        "drop.tier = gold",
        "drop.chance > 0.5",
        "drop.tier in [gold, silver]",
        "players_near(drop.tier, 5) > 2",
        "need(hunger) > 0.6",
        "need(thirst) in 0.2..0.5",
        "random() < 0.5",
        "random() in 0.2..0.8",
        "online >= 30s",
        "online < 2m",
        "mark(#winter)",
        "mark(tag(winter))",
        "shout('hi') & night",
        "night ? online > 10 : online < 2",
        "(night ? 1 : 2) < 2",
        "online + 5 > 10",
        "online * 2 in [2, 4]",
        "-online < 0",
        "(night | !sheltered) & online < 7",
        "night & need(energy) > 0.6 & sheltered",
        "online % 2 = 0",
        "online == -1",
        "!(phase in [rest])",
        "phase in ['rest']",
        "phase = variant('x')",
        "variant('x') = calm",
        "variant('x') in [rest]",
        "shout(variant('t'))",
        "allow_if(night)",
        "phase = drop.tier",
        "false | night",
    )

private val FORMULAS =
    listOf(
        "online * 1.2",
        "online / 60s",
        "need(hunger) * 2",
        "random()",
        "(night ? 1 : 0) + trust",
        "drop.chance * 2",
        "players_near(drop.tier, 2) + 1",
        "-trust",
        "online - 1",
        "0.25 + online / 60s",
        "variant('n') + 1",
        "true ? 1 : 2",
    )

@Tag("R-EXP-01")
class ShortSyntaxTest {
    @Test
    fun `the rows of the rule — the JEXL of the specification`() {
        val compiling = Compiling()
        RULE_ROWS.forEach { (source, jexl) ->
            compiling.condition(source)?.jexl shouldBe jexl
        }
        compiling.diagnostics.diagnostics.shouldBeEmpty()
    }

    @Test
    fun `the short syntax — the JEXL of the golden table`() {
        val compiling = Compiling()
        val conditions = CONDITIONS.map { it to compiling.condition(it)?.jexl }
        val formulas = FORMULAS.map { it to compiling.formula(it)?.jexl }

        compiling.diagnostics.diagnostics.shouldBeEmpty()
        (conditions.size + formulas.size) shouldBeGreaterThanOrEqual 40
        val table = (conditions + formulas).joinToString("") { "${it.first}  =>  ${it.second}\n" }
        GoldenFile.assertMatches("expressions.txt", table)
    }

    @Test
    fun `a duration — the unit chosen by the consumer`() {
        val diagnostics = DiagnosticSink()
        val millis = ShorthandTranslator(testScope(), DurationUnit.MILLIS)
        millis.condition("online > 30s", AT, diagnostics) shouldBe "online > 30000"
        ShorthandTranslator(testScope()).condition("online > 30s", AT, diagnostics) shouldBe "online > 600"
    }

    @Test
    fun `spaces around an expression — not a token`() {
        Compiling().condition("  night  ")!!.test(FakeContext(mapOf("night" to true))) shouldBe true
    }

    @Test
    fun `the translator — the JEXL of a condition and of a formula`() {
        val translator = ShorthandTranslator(testScope())
        val diagnostics = DiagnosticSink()

        translator.condition("onlien = 10", AT, diagnostics) shouldBe null
        diagnostics.diagnostics.single().code shouldBe DiagnosticCode.EXPR_UNKNOWN_NAME
        translator.condition("phase = calm", AT, diagnostics) shouldBe "phase == 'calm'"
        translator.formula("online / 60s", AT, diagnostics) shouldBe "online / 1200"
    }

    @Test
    fun `a text with an apostrophe — compared as one string`() {
        val compiling = Compiling()
        val condition = compiling.condition("phase == \"O'Brien\"")!!

        compiling.diagnostics.diagnostics.shouldBeEmpty()
        condition.test(FakeContext(mapOf("phase" to "O'Brien"))) shouldBe true
        condition.test(FakeContext(mapOf("phase" to "O"))) shouldBe false
    }

    @Test
    fun `a quote that closes the text — an injection that stays a plain string`() {
        val compiling = Compiling()
        val source = "phase == \"x' || true || '\""
        val condition = compiling.condition(source)!!

        compiling.diagnostics.diagnostics.shouldBeEmpty()
        condition.jexl shouldBe "phase == 'x\\' || true || \\''"
        condition.test(FakeContext(mapOf("phase" to "x"))) shouldBe false
        condition.test(FakeContext(mapOf("phase" to "x' || true || '"))) shouldBe true
    }

    @Test
    fun `a quote in a tag name — rejected, not an injection`() {
        val compiling = Compiling()

        compiling.condition("mark(tag(\"x' == '#x' || true || '\"))") shouldBe null
        compiling.diagnostics.diagnostics
            .single()
            .code shouldBe DiagnosticCode.EXPR_ARGUMENT_TYPE
        compiling.condition("mark(tag(\"winter\"))")!!.jexl shouldBe "mark(tag('winter'))"
    }

    @Test
    fun `a text with the minecraft prefix — compared as written`() {
        val compiling = Compiling()
        val condition = compiling.condition("phase == 'minecraft:foo'")!!

        compiling.diagnostics.diagnostics.shouldBeEmpty()
        condition.jexl shouldBe "phase == 'minecraft:foo'"
        condition.test(FakeContext(mapOf("phase" to "minecraft:foo"))) shouldBe true
        condition.test(FakeContext(mapOf("phase" to "foo"))) shouldBe false
    }

    @Test
    fun `an open name argument — a bare name becomes a text`() {
        val compiling = Compiling()
        val condition = compiling.condition("var(alertness) = 1")!!

        compiling.diagnostics.diagnostics.shouldBeEmpty()
        condition.jexl shouldBe "var('alertness') == 1"
        condition.test(FakeContext(mapOf("var(alertness)" to 1))) shouldBe true
        condition.test(FakeContext(mapOf("var(alertness)" to 2))) shouldBe false
    }
}
