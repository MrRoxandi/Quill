package dev.roxandi.quill.actions

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.testkit.VirtualClock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ActionEdgeCaseTest {
    private val harness = Harness()

    @Test
    @Tag("R-ACT-05")
    fun `a word without arguments — an unknown argument has no hint`() {
        harness.one("strike{nothing=1}")

        val found = harness.reports.single()
        found.code.id shouldBe "QL-ACT-012"
        found.message shouldBe "unknown argument \"nothing\""
        found.hint.shouldBeNull()
    }

    @Test
    @Tag("R-ACT-05")
    fun `a long form delay that is a collection — QL-ACT-001 names it`() {
        harness.single(items("mechanic: say", "    text: one", "    delay: [1]"))
        harness.reports.single().message shouldBe "expected a duration, got a list"

        val map = Harness()
        map.single(items("mechanic: say", "    text: one", "    delay: {time: 1}"))
        map.reports.single().message shouldBe "expected a duration, got a map"
    }

    @Test
    @Tag("R-ACT-05")
    fun `a long form target that is not a word — QL-ACT-001`() {
        harness.single(items("mechanic: say", "    text: one", "    target: [here]"))

        harness.reports.single().message shouldBe "a target is written as @name{args}"
    }

    @Test
    @Tag("R-ACT-05")
    fun `a long form with an unknown mechanic or targeter — QL-ACT-011`() {
        harness.single(items("mechanic: dance"))
        harness.reports
            .single()
            .code.id shouldBe "QL-ACT-011"

        val target = Harness()
        target.single(items("mechanic: say", "    text: one", "    target: '@ghost'"))
        target.reports
            .single()
            .code.id shouldBe "QL-ACT-011"

        val junk = Harness()
        junk.single(items("mechanic: say", "    text: one", "    target: '@here{r=4} and more'"))
        junk.reports.single().message shouldBe "unexpected \"and more\" after the targeter"
    }

    @Test
    @Tag("R-ACT-06")
    fun `a condition that does not compile — the expression code is kept`() {
        harness.one("say{text=one} ?(")
        harness.reports
            .single()
            .code.id shouldBe "QL-EXP-005"

        val flow = Harness()
        flow.single(items("sequence:", "      - say{text=one}", "    if: '('"))
        flow.reports
            .single()
            .code.id shouldBe "QL-EXP-005"
    }

    @Test
    @Tag("R-ACT-03")
    fun `a bad delay or chance of a flow — QL-ACT-001 and QL-ACT-012`() {
        harness.single(items("sequence:", "      - say{text=one}", "    delay: soon"))
        harness.reports
            .single()
            .code.id shouldBe "QL-ACT-001"

        val chance = Harness()
        chance.single(items("chance: often", "    do:", "      - say{text=one}"))
        chance.reports
            .single()
            .code.id shouldBe "QL-ACT-012"
    }

    @Test
    @Tag("R-ACT-03")
    fun `a choice that does not compile — the whole flow is dropped`() {
        harness
            .single(
                """
                items:
                  - random:
                      - dance
                """.trimIndent(),
            ).shouldBeNull()

        harness.reports
            .single()
            .code.id shouldBe "QL-ACT-011"
    }

    @Test
    @Tag("R-ACT-03")
    fun `an if without then — QL-ACT-001`() {
        harness.single(items("if: online > 1", "    else:", "      - say{text=one}"))

        harness.reports.single().message shouldBe "missing \"then\""
    }

    @Test
    @Tag("R-ACT-03")
    fun `a repeat without times or with a bad every — QL-ACT-001 and QL-ACT-012`() {
        harness.single(items("repeat:", "      every: 1s", "    do:", "      - say{text=one}"))
        harness.reports.single().message shouldBe "repeat takes a number of times from 1 to 100"

        val every = Harness()
        every.single(items("repeat: 2", "    every: soon", "    do:", "      - say{text=one}"))
        every.reports
            .single()
            .code.id shouldBe "QL-ACT-012"
    }

    @Test
    @Tag("R-ACT-03")
    fun `a choice that is a map without do — the map is an action of its own`() {
        val parsed =
            harness.single(
                """
                items:
                  - random:
                      - mechanic: say
                        text: one
                """.trimIndent(),
            )!!

        parsed.branches.single().weight shouldBe 1.0
        parsed.branches
            .single()
            .actions
            .single()
            .mechanic.name shouldBe "say"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-06")
    fun `a condition with brackets, a quote and a delay — the delay is found outside them`() {
        val parsed = harness.one("""say{text=one} ?online in [1, 2] && (count > 1) && drop.id != "a~b" ~1s""")!!

        parsed.condition!!.jexl shouldContain "[1, 2]"
        parsed.condition.jexl shouldContain "'a~b'"
        parsed.delay shouldBe java.time.Duration.ofSeconds(1)
    }

    @Test
    @Tag("R-ACT-05")
    fun `a targeter the mechanic accepts — it is kept`() {
        val parsed = harness.one("strike @self")!!

        parsed.targeter!!.name shouldBe "self"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `a mechanic name that is not a word — QL-ACT-001`() {
        harness.single(items("mechanic: 'a b'"))

        harness.reports.single().message shouldBe "a mechanic is a name, such as sound"
    }

    @Test
    @Tag("R-ACT-05")
    fun `a handler of one line — it is an action list of one`() {
        val plan = harness.on("on:\n  start: say{text=one}")

        plan.handlers
            .single()
            .actions
            .single()
            .mechanic.name shouldBe "say"
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-05")
    fun `an empty or broken action string — QL-ACT-001 at what was expected`() {
        val cases =
            mapOf(
                "?online > 1" to "expected a mechanic",
                "say{text=one} @" to "expected a targeter",
                "say {text=one}" to """unexpected "{text=one}"""",
                "say{a/b=c}" to "not an argument name: a/b",
                "say{foo}" to "an argument is written as name=value",
                "say{a b=c}" to "an argument is written as name=value",
            )

        cases.forEach { (line, message) ->
            val one = Harness()
            one.one(line).shouldBeNull()
            one.reports.single().message shouldBe message
        }
    }

    @Test
    @Tag("R-ACT-05")
    fun `an event key that is not a word — QL-ACT-001`() {
        harness.on("on:\n  '@self':\n    - say{text=one}")

        harness.reports.single().message shouldBe "expected an event"
    }

    @Test
    @Tag("R-ACT-03")
    fun `a delay line with a bad duration — QL-ACT-001 and the offset stays`() {
        val parsed =
            harness.list(
                """
                items:
                  - delay{soon}
                  - say{text=one}
                """.trimIndent(),
            )

        parsed.single().delay.shouldBeNull()
        harness.reports
            .single()
            .code.id shouldBe "QL-ACT-001"
    }

    @Test
    @Tag("R-ACT-05")
    fun `a long message — the word is cut`() {
        harness.one("x".repeat(70))

        harness.reports.single().message shouldEndWith "…\""
    }

    @Test
    @Tag("R-ACT-05")
    fun `a registry — a repeated name and a name that is not a word are refused`() {
        val registry = testRegistry()

        assertThrows(IllegalArgumentException::class.java) { registry.mechanic(MechanicDef("say")) }
        assertThrows(IllegalArgumentException::class.java) { registry.mechanic(MechanicDef("not a word")) }
        assertThrows(IllegalArgumentException::class.java) { registry.event(EventDef("not a word")) }
        assertThrows(IllegalArgumentException::class.java) { registry.targeter(TargeterDef("not a word")) }
    }

    @Test
    @Tag("R-ACT-01")
    fun `a mechanic named delay — refused, the delay line is the scheduler`() {
        assertThrows(IllegalArgumentException::class.java) { ActionRegistry().mechanic(MechanicDef("delay")) }
    }

    @Test
    @Tag("R-ACT-01")
    fun `a piece of a word — its YAML type`() {
        typeOf("true") shouldBe ScalarType.BOOL
        typeOf("false") shouldBe ScalarType.BOOL
        typeOf("-3") shouldBe ScalarType.INT
        typeOf("2.5") shouldBe ScalarType.FLOAT
        typeOf("2s") shouldBe ScalarType.STRING
    }

    @Test
    @Tag("R-ACT-07")
    fun `an event argument with a substitution — it is checked against the event`() {
        val registry =
            ActionRegistry().apply {
                mechanic(MechanicDef("say", mapOf("text" to VALUES.text)))
                event(EventDef("start", args = mapOf("text" to VALUES.text), provides = mapOf("p" to String::class)))
            }
        val compiler = ActionCompiler(registry, testScope(), VALUES, VirtualClock()) { }
        val sink = DiagnosticSink()

        compiler.compile(
            nodeOf(doc("on:", """  start{text="hi {p}"}:""", "    - say{text=one}"), "on"),
            sink,
        )
        sink.diagnostics.shouldBeEmpty()

        compiler.compile(nodeOf(doc("on:", "  start{text=}:", "    - say{text=one}"), "on"), sink)
        sink.diagnostics
            .single()
            .code.id shouldBe "QL-ACT-001"
    }

    @Test
    @Tag("R-ACT-06")
    fun `a variable the event also has in the scope — the scope one stays`() {
        val registry =
            ActionRegistry().apply {
                mechanic(MechanicDef("say", mapOf("text" to VALUES.text)))
                event(EventDef("start", provides = mapOf("online" to Int::class)))
            }
        val sink = DiagnosticSink()
        val compiler = ActionCompiler(registry, testScope(), VALUES, VirtualClock()) { }
        val plan = compiler.compile(nodeOf("on:\n  start:\n    - say{text=one} ?online > 1", "on"), sink)

        plan.handlers
            .single()
            .actions
            .single()
            .condition!!
            .jexl shouldBe "(online > 1)"
        sink.diagnostics.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-09")
    fun `a mechanic that throws without a message — the class name and no line break`() {
        val found = ArrayList<Diagnostic>()
        val runtime = ActionRuntime { found += it }
        val actions = harness.list("items:\n  - say{text=one}")

        runtime.run(actions, harness.context(), ThrowingHost(IllegalStateException()))
        found.single().message shouldEndWith "IllegalStateException"

        found.clear()
        runtime.run(actions, harness.context(), ThrowingHost(IllegalStateException("a\nb")))
        found.single().message shouldContain "a b"
    }

    private class ThrowingHost(
        private val error: Exception,
    ) : ActionHost {
        override fun resolve(
            targeter: String,
            args: Map<String, Any>,
            ctx: ActionContext,
        ): List<Any> = emptyList()

        override fun execute(
            mechanic: String,
            args: Map<String, Any>,
            targets: List<Any>,
            ctx: ActionContext,
        ): Unit = throw error

        override fun schedule(
            delay: java.time.Duration,
            task: () -> Unit,
        ) {
            task()
        }
    }
}
