package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.SourcePos
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-EXP-04")
class CompileErrorTest {
    private fun fails(
        source: String,
        code: DiagnosticCode,
        formula: Boolean = false,
    ): String {
        val compiling = Compiling()
        assertNull(if (formula) compiling.formula(source) else compiling.condition(source), source)
        val found = compiling.diagnostics.diagnostics.single()
        found.code shouldBe code
        found.pos shouldBe AT
        return "${found.message} ${found.hint}"
    }

    @Test
    fun `an unknown name — QL-EXP-001 with a hint`() {
        fails("onlien < 10", DiagnosticCode.EXPR_UNKNOWN_NAME)
            .shouldContain("online")
        fails("phaze = calm", DiagnosticCode.EXPR_UNKNOWN_NAME)
            .shouldContain("phase")
        fails("drop.tire = gold", DiagnosticCode.EXPR_UNKNOWN_NAME)
            .shouldContain("drop.tier")
        fails("drop.xyz = gold", DiagnosticCode.EXPR_UNKNOWN_NAME)
        fails("shout", DiagnosticCode.EXPR_UNKNOWN_NAME)
            .shouldContain("shout(")
        fails("need(hunger) > 0.5 & zzz", DiagnosticCode.EXPR_UNKNOWN_NAME)
        fails("players_near(drop.tier, 2) & onlien", DiagnosticCode.EXPR_UNKNOWN_NAME)
    }

    @Test
    fun `an argument outside the declared set — QL-EXP-002 with a hint`() {
        fails("need(hungr) > 0.5", DiagnosticCode.EXPR_ARGUMENT_NOT_ALLOWED)
            .shouldContain("hunger")
        fails("need(joy) > 0", DiagnosticCode.EXPR_ARGUMENT_NOT_ALLOWED)
        fails("phase = calm & need(zzz) > 0", DiagnosticCode.EXPR_ARGUMENT_NOT_ALLOWED)
    }

    @Test
    fun `a wrong number or type of arguments — QL-EXP-003`() {
        listOf(
            "need() > 0",
            "need(hunger, thirst) > 0",
            "need(1) > 0",
            "players_near(drop.tier)",
            "players_near(drop.tier, 1, 2) > 0",
            "shout(1)",
            "random(1) > 0",
            "tag()",
            "tag('a', 'b')",
            "night(1)",
            "tag(true)",
            "need(true) > 0",
        ).forEach { fails(it, DiagnosticCode.EXPR_ARGUMENT_TYPE) }
    }

    @Test
    fun `a result that is not true or false — QL-EXP-004`() {
        listOf(
            "online",
            "online + 1",
            "phase",
            "need(hunger)",
            "drop.chance",
            "random",
        ).forEach { fails(it, DiagnosticCode.EXPR_RESULT_TYPE) }
        listOf("night", "phase", "night | sheltered").forEach {
            fails(it, DiagnosticCode.EXPR_RESULT_TYPE, formula = true)
        }
    }

    @Test
    fun `a malformed expression — a wrong value`() {
        listOf(
            "",
            "   ",
            "night &",
            "& night",
            "(night",
            "night)",
            "night night",
            "need(hunger > 1",
            "phase in [rest",
            "phase in rest",
            "trust between 1 2",
            "online in 1",
            "phase = 'calm",
            "online > 1x",
            "online > .5",
            "online > 1e999",
            "phase + 1",
            "night + 1 > 1",
            "phase > calm",
            "night & online",
            "-night",
            "!online",
            "phase in 1..2",
            "online in [rest]",
            "night in [true]",
            "online = phase",
            "phase = true",
            "online = night",
            "#a = #b",
            "#a in [rest]",
            "variant('x') in ['a', 1]",
            "tag",
            "drop.1",
            "1 < online < 3",
            "online ? 1 : night",
            "night ? 1",
            "\${phase}",
            "near(#, 1)",
            "light > @",
            "# > 1",
            "online > 1.01s",
        ).forEach { fails(it, DiagnosticCode.VALUE_TYPE) }
    }

    @Test
    fun `a duration out of range — a wrong value`() {
        fails("online > 9999999999999999999d", DiagnosticCode.VALUE_TYPE)
        fails("online > 999999999999999999d", DiagnosticCode.VALUE_TYPE)
    }

    @Test
    fun `a diagnostic — keeps the position of the expression`() {
        val compiling = Compiling()
        val at = SourcePos("drops/box.yml", 12, 5)
        compiling.compiler.condition("onlien > 1", at, compiling.diagnostics)
        compiling.diagnostics.diagnostics
            .single()
            .pos shouldBe at
    }
}
