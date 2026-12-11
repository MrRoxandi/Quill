package dev.roxandi.quill.actions

import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class OnBlockTest {
    private val harness = Harness()

    @Test
    @Tag("R-ACT-05")
    fun `an on block — a handler for every event with its arguments`() {
        val plan =
            harness.on(
                """
                on:
                  start:
                    - say{text=hi {player}}
                  tick{every=5s}:
                    - say{text=tick}
                """.trimIndent(),
            )

        plan.handlers.map { it.event.name } shouldBe listOf("start", "tick")
        plan.handlers[1].event.args shouldBe mapOf("every" to QDuration(100))
        plan.handlers[1]
            .actions
            .single()
            .mechanic.args shouldBe mapOf("text" to "tick")
        plan.of("start").size shouldBe 1
        plan.of("finish").shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `a deleted handler — it is not in the set`() {
        val plan = harness.on("on:\n  finish: ~")

        plan.handlers.shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `an on block that is not a map — QL-ACT-001`() {
        val plan = harness.on("on: hello")

        plan.handlers.shouldBeEmpty()
        harness.diagnostics.diagnostics
            .single()
            .code.id shouldBe "QL-ACT-001"
    }

    @Test
    @Tag("R-ACT-05")
    fun `an unknown event — QL-ACT-011 with the registered names`() {
        harness.on("on:\n  dance:\n    - say{text=one}")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-011"
        found.message shouldBe "unknown event \"dance\""
        found.hint shouldBe "registered: finish, player_enter, start, tick"
    }

    @Test
    @Tag("R-ACT-05")
    fun `an unknown mechanic or targeter — QL-ACT-011 at the word`() {
        harness.one("dance{}")
        harness.diagnostics.diagnostics
            .single()
            .code.id shouldBe "QL-ACT-011"

        val target = Harness()
        target.one("say{text=one} @ghost")
        val found = target.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-011"
        found.message shouldBe "unknown targeter \"ghost\""
    }

    @Test
    @Tag("R-ACT-05")
    fun `a targeter the mechanic does not accept — QL-ACT-011`() {
        harness.one("strike @all")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-011"
        found.message shouldBe "strike accepts self"
        found.pos.line shouldBe 2
    }

    @Test
    @Tag("R-ACT-05")
    fun `a bad argument — QL-ACT-012 at the value`() {
        val line = "sound{s=entity.generic.explode, volume=loud}"
        harness.one(line)

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-012"
        found.message shouldBe "expected a decimal, got \"loud\""
        found.pos.line shouldBe 2
        found.pos.column shouldBe "  - ".length + line.indexOf("loud") + 1
    }

    @Test
    @Tag("R-ACT-05")
    fun `an unknown argument — QL-ACT-012 with the registered ones`() {
        harness.one("sound{s=entity.generic.explode, volume=2, pitch=1}")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-012"
        found.message shouldBe "unknown argument \"pitch\""
        found.hint shouldBe "registered: s, volume"
    }

    @Test
    @Tag("R-ACT-05")
    fun `an event argument of a wrong type — QL-ACT-012`() {
        harness.on("on:\n  tick{every=soon}:\n    - say{text=one}")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-012"
        found.message shouldBe "expected a duration, got \"soon\""
    }

    @Test
    @Tag("R-ACT-05")
    fun `a long form without a mechanic — QL-ACT-001`() {
        harness.single("items:\n  - mechanic: [say]")

        harness.diagnostics.diagnostics
            .single()
            .message shouldBe "a mechanic is a name, such as sound"

        val missing = Harness()
        missing.single("items:\n  - text: hello")

        missing.diagnostics.diagnostics
            .single()
            .message shouldBe "missing \"mechanic\""
    }

    @Test
    @Tag("R-ACT-05")
    fun `text after an event — QL-ACT-001`() {
        harness.on("on:\n  tick{every=5s} soon:\n    - say{text=one}")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-001"
        found.message shouldBe "unexpected \"soon\" after the event"
    }

    @Test
    @Tag("R-ACT-06")
    fun `a variable of the event — the condition and the substitution see it`() {
        harness.on(
            """
            on:
              player_enter{r=4}:
                - say{text="hi {player}"} ?online > 1
            """.trimIndent(),
        )
        harness.reports.shouldHaveNoDiagnostics()
    }

    @Test
    @Tag("R-ACT-06")
    fun `a variable the event does not provide — QL-ACT-013 with the variables it does`() {
        harness.on("on:\n  player_enter{r=4}:\n    - say{text=one} ?mood == 'calm'")

        val found = harness.reports.shouldHaveDiagnostic("QL-ACT-013", line = 3)
        found.hint!!.shouldContain("the event \"player_enter\" provides player")
    }

    @Test
    @Tag("R-ACT-06")
    fun `a variable of an event that provides nothing — QL-ACT-013 without a list`() {
        harness.on("on:\n  finish:\n    - say{text=one} ?mood == 'calm'")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-013"
        found.hint!!.shouldContain("the event \"finish\" provides no variables")
    }

    @Test
    @Tag("R-ACT-06")
    fun `a variable of an action list outside on — QL-ACT-013 of the scope`() {
        harness.one("say{text=one} ?mood == 'calm'")

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-013"
        found.hint!!.shouldContain("the scope declares no such variable")
    }

    @Test
    @Tag("R-ACT-07")
    fun `an unknown substitution — QL-ACT-014 at its brace`() {
        val yaml =
            """
            on:
              finish:
                - say{text=hi {mood}}
            """.trimIndent()
        harness.on(yaml)

        val found = harness.reports.shouldHaveDiagnostic("QL-ACT-014", line = 3)
        found.message shouldBe "unknown substitution \"{mood}\""
        found.pos.column shouldBe yaml.lines()[2].indexOf("{mood}") + 1
    }

    @Test
    @Tag("R-ACT-07")
    fun `a substitution of an object field — the object is enough`() {
        val parsed = harness.one("say{text=drop {drop.id}}")!!

        parsed.mechanic.args["text"] shouldBe "drop {drop.id}"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-07")
    fun `a template parameter — it is not a substitution of an action`() {
        val parsed = harness.one("say{text=\"start \${label}\"}")!!

        parsed.mechanic.args["text"] shouldBe "start \${label}"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `the examples of the repository — the on block of the base template compiles`() {
        val plan = harness.on(FixtureLoader.text("things/templates/base.yml"))

        plan.handlers.map { it.event.name } shouldBe listOf("start", "finish")
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `two handlers of one event — both run, and their arguments tell them apart`() {
        val plan =
            harness.on(
                """
                on:
                  tick{every=1s}:
                    - say{text=fast}
                  tick{every=60s}:
                    - say{text=slow}
                """.trimIndent(),
            )

        plan.of("tick").map { it.event.args["every"] } shouldBe listOf(QDuration(20), QDuration(1200))
        harness.runtime.run(plan, harness.context(event = "tick"), harness.host)
        harness.host.executed.map { it.args["text"] } shouldBe listOf("fast", "slow")
    }

    @Test
    @Tag("R-ACT-05")
    fun `handlers of several events — of keeps the order of the file within each event`() {
        val plan =
            harness.on(
                """
                on:
                  tick{every=1s}:
                    - say{text=b}
                  start:
                    - say{text=a}
                  tick{every=60s}:
                    - say{text=d}
                  finish:
                    - say{text=e}
                """.trimIndent(),
            )

        plan.of("tick").map {
            it.actions
                .single()
                .mechanic.args["text"]
        } shouldBe listOf("b", "d")
        plan.of("start").map {
            it.actions
                .single()
                .mechanic.args["text"]
        } shouldBe listOf("a")
    }

    @Test
    @Tag("R-ACT-05")
    fun `a handler with one bad action — the whole handler is left out`() {
        val plan =
            harness.on(
                """
                on:
                  start:
                    - say{text=ok}
                    - bogus{}
                  finish:
                    - say{text=ok}
                """.trimIndent(),
            )

        plan.handlers.map { it.event.name } shouldBe listOf("finish")
        plan.of("start").shouldBeEmpty()
        harness.codes shouldBe listOf("QL-ACT-011")
    }

    fun `an absent list of actions — nothing to compile`() {
        harness.compiler.actions(null, harness.diagnostics).shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }
}
