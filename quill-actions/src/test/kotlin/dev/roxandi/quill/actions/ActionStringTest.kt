package dev.roxandi.quill.actions

import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.core.value.QId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ActionStringTest {
    private val harness = Harness()

    @Test
    @Tag("R-ACT-02")
    fun `a delay shorter than a tick — kept in milliseconds, added to a delay line before it`() {
        harness.one("sound{s=entity.generic.explode} ~120ms")!!.delay shouldBe java.time.Duration.ofMillis(120)
        harness.single(items("mechanic: say", "    text: one", "    delay: 15ms"))!!.delay shouldBe
            java.time.Duration.ofMillis(15)

        val list = harness.list(items("delay{1s}", "  - sound{s=entity.generic.explode} ~120ms"))

        list.single().delay shouldBe java.time.Duration.ofMillis(1_120)
        harness.diagnostics.diagnostics.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-02")
    fun `a line — every part is compiled`() {
        val parsed = harness.one("sound{s=entity.generic.explode, volume=2} @here{r=4} ?online > 1 ~2s")

        parsed!!.mechanic.name shouldBe "sound"
        parsed.mechanic.args shouldBe mapOf("s" to QId("entity.generic.explode"), "volume" to 2.0)
        parsed.targeter!!.name shouldBe "here"
        parsed.targeter.args shouldBe mapOf("r" to 4.0)
        parsed.condition!!.jexl shouldBe "(online > 1)"
        parsed.delay shouldBe java.time.Duration.ofSeconds(2)
        parsed.branches.shouldBeEmpty()
        parsed.otherwise.shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-02")
    fun `the long form — the same action as the short one`() {
        val short = harness.one("sound{s=entity.generic.explode, volume=2} @here{r=4} ?online > 1 ~2s")!!
        val long =
            harness.single(
                """
                items:
                  - mechanic: sound
                    s: entity.generic.explode
                    volume: 2
                    target: '@here{r=4}'
                    if: online > 1
                    delay: 2s
                """.trimIndent(),
            )!!

        long.mechanic.name shouldBe short.mechanic.name
        long.mechanic.args shouldBe short.mechanic.args
        long.targeter!!.name shouldBe short.targeter!!.name
        long.targeter.args shouldBe short.targeter.args
        long.condition!!.jexl shouldBe short.condition!!.jexl
        long.delay shouldBe short.delay
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-02")
    fun `a mechanic without braces — no arguments and no targeter`() {
        val parsed = harness.one("strike")!!

        parsed.mechanic.name shouldBe "strike"
        parsed.mechanic.args.shouldBeEmpty()
        parsed.targeter.shouldBeNull()
        parsed.condition.shouldBeNull()
        parsed.delay.shouldBeNull()
    }

    @Test
    @Tag("R-ACT-02")
    fun `a quoted value — keeps its colon, comma and braces`() {
        val parsed = harness.one("""'command{cmd="say Cargo: hello, {drop.id}"} @all'""")!!

        parsed.mechanic.args["cmd"] shouldBe "say Cargo: hello, {drop.id}"
        parsed.targeter!!.name shouldBe "all"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-02")
    fun `a broken line — QL-ACT-001 at the part that broke`() {
        val broken =
            listOf(
                "sound{s=entity.generic.explode" to "unbalanced {",
                "sound{s=}" to "argument s has no value",
                "sound{s=entity.generic.explode} extra" to "unexpected \"extra\"",
                "sound{s=entity.generic.explode} ?" to "empty condition",
                "sound{s=entity.generic.explode} @self @here" to "unexpected \"@here\"",
                "sound{s=a]b}" to "unbalanced brackets",
            )

        broken.forEach { (line, message) ->
            val one = Harness()
            one.one(line).shouldBeNull()
            val found = one.diagnostics.diagnostics.single()
            found.code.id shouldBe "QL-ACT-001"
            found.message shouldBe message
            // Every line here is the second line of the YAML; the column points inside the action string.
            found.pos.line shouldBe 2
            found.pos.column shouldBeGreaterThan 4
        }
    }

    @Test
    @Tag("R-ACT-02")
    fun `a bad delay — QL-ACT-001 at the delay`() {
        harness.one("sound{s=entity.generic.explode} ~soon").shouldBeNull()

        val found = harness.diagnostics.diagnostics.single()
        found.code.id shouldBe "QL-ACT-001"
        found.message shouldBe "expected a duration, got \"soon\""
        found.pos.line shouldBe 2
        found.pos.column shouldBe "  - sound{s=entity.generic.explode} ~".length + 1
    }

    @Test
    @Tag("R-ACT-02")
    fun `a bare ~ — nothing to run`() {
        harness.list("items:\n  - ~").shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-02")
    fun `a list where an action is expected — QL-ACT-001`() {
        harness.list("items:\n  - - say{text=one}").shouldBeEmpty()

        harness.diagnostics.diagnostics
            .single()
            .code.id shouldBe "QL-ACT-001"
    }

    @Test
    @Tag("R-ACT-02")
    fun `a map with a mechanic and a flow key — the mechanic decides`() {
        val parsed =
            harness.single(
                """
                items:
                  - mechanic: say
                    text: hello
                    sequence: [one]
                """.trimIndent(),
            )!!

        parsed.mechanic.name shouldBe "say"
        parsed.mechanic.args shouldBe mapOf("text" to "hello")
        harness.codes shouldBe listOf("QL-ACT-012")
    }
}
