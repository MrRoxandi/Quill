package dev.roxandi.quill.actions

import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

// Where a consumer found the event: `on: player_enter{r=4} -> alert`, the event at column 9.
private val AT = SourcePos("behaviors/horse.yml", 5, 9)

@Tag("R-ACT-05")
class EventStringTest {
    private val harness = Harness()

    private fun event(text: String): CompiledCall? = harness.compiler.event(text, AT, harness.diagnostics)

    @Test
    fun `an event with arguments — its name, checked arguments and position`() {
        val event = event("player_enter{r=4}").shouldNotBeNull()

        event.name shouldBe "player_enter"
        event.args shouldBe mapOf("r" to 4.0)
        event.pos shouldBe AT
        harness.reports.shouldHaveNoDiagnostics()
    }

    @Test
    fun `an event after spaces — the position of its word`() {
        event("  finish").shouldNotBeNull().pos shouldBe SourcePos(AT.file, AT.line, AT.column + 2)
    }

    @Test
    fun `an unknown event — QL-ACT-011 at the word with the registered names`() {
        event("dance{r=1}").shouldBeNull()

        val found = harness.reports.shouldHaveDiagnostic("QL-ACT-011", AT.line, AT.column, AT.file)
        found.hint shouldBe "registered: finish, player_enter, start, tick"
    }

    @Test
    fun `a bad argument — QL-ACT-012 at the argument`() {
        event("player_enter{r=far}")

        harness.reports
            .shouldHaveDiagnostic("QL-ACT-012", AT.line, AT.column + 15, AT.file)
            .hint
            .shouldNotBeNull()
    }

    @Test
    fun `text after the event — QL-ACT-001 at that text`() {
        event("finish -> alert").shouldBeNull()

        harness.reports.shouldHaveDiagnostic("QL-ACT-001", AT.line, AT.column + 7, AT.file).message shouldContain
            "\"-> alert\" after the event"
    }

    @Test
    fun `no event at all — QL-ACT-001`() {
        event("").shouldBeNull()

        harness.reports.shouldHaveDiagnostic("QL-ACT-001", AT.line, AT.column, AT.file)
    }

    @Test
    @Tag("R-ACT-06")
    fun `actions of the event — the condition and the substitutions see what it provides`() {
        val event = event("start").shouldNotBeNull()

        val actions =
            harness.compiler.actions(
                nodeOf(item("say{text=hi {player}} ?player == 'Ann'"), "items"),
                event,
                harness.diagnostics,
            )

        harness.reports.shouldHaveNoDiagnostics()
        actions.single().mechanic.args shouldBe mapOf("text" to "hi {player}")
        actions.single().condition.shouldNotBeNull()
    }

    @Test
    @Tag("R-ACT-06")
    fun `actions of an event that provides nothing — QL-ACT-013 and QL-ACT-014`() {
        val event = event("finish").shouldNotBeNull()

        harness.compiler.actions(
            nodeOf(item("say{text=hi {player}} ?player == 'Ann'"), "items"),
            event,
            harness.diagnostics,
        )

        harness.reports
            .shouldHaveDiagnostic("QL-ACT-013", line = 2)
            .hint
            .shouldNotBeNull() shouldContain
            "the event \"finish\" provides no variables"
        harness.reports.shouldHaveDiagnostic("QL-ACT-014", line = 2)
    }

    @Test
    @Tag("R-ACT-06")
    fun `a condition of the event — it sees what the event provides, another variable is QL-ACT-013`() {
        val event = event("player_enter").shouldNotBeNull()

        harness.compiler
            .condition(nodeOf("if: player == 'Ann' && online > 1", "if"), event, harness.diagnostics)
            .shouldNotBeNull()
        harness.reports.shouldHaveNoDiagnostics()

        harness.compiler.condition(nodeOf("if: mood == 'calm'", "if"), event, harness.diagnostics).shouldBeNull()
        harness.reports
            .shouldHaveDiagnostic("QL-ACT-013", 1, 5, "actions.yml")
            .hint
            .shouldNotBeNull() shouldContain
            "the event \"player_enter\" provides player"
    }

    @Test
    fun `an event that is not registered — an exception, not a diagnostic`() {
        val made = CompiledCall("dance", emptyMap(), AT)

        assertThrows(IllegalArgumentException::class.java) {
            harness.compiler.actions(null, made, harness.diagnostics)
        }
        assertThrows(IllegalArgumentException::class.java) {
            harness.compiler.condition(nodeOf("if: true", "if"), made, harness.diagnostics)
        }
    }
}
