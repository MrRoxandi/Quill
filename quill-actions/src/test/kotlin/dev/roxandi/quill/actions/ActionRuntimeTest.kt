package dev.roxandi.quill.actions

import dev.roxandi.quill.testkit.FakeActionHost
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

class ActionRuntimeTest {
    private val harness = Harness()

    @Test
    @Tag("R-ACT-08")
    fun `a condition that is false — the action is skipped`() {
        harness.run("items:\n  - say{text=one} ?online > 1", harness.context(mapOf("online" to 0)))

        harness.host.executed.shouldBeEmpty()
        harness.warnings.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-08")
    fun `a condition that is true — the action runs`() {
        harness.run("items:\n  - say{text=one} ?online > 1", harness.context(mapOf("online" to 5)))

        harness.host.executed
            .single()
            .mechanic shouldBe "say"
    }

    @Test
    @Tag("R-ACT-08")
    fun `a delay — the host runs the action when the clock reaches it`() {
        harness.run("items:\n  - say{text=one} ~2s")

        harness.host.executed.shouldBeEmpty()
        harness.host.scheduled shouldBe 1

        harness.host.advance(2.seconds)

        harness.host.executed
            .single()
            .mechanic shouldBe "say"
        harness.host.scheduled shouldBe 0
    }

    @Test
    @Tag("R-ACT-08")
    fun `a delay of zero — the action runs at once`() {
        harness.run("items:\n  - say{text=one} ~0")

        harness.host.executed
            .single()
            .mechanic shouldBe "say"
        harness.host.scheduled shouldBe 0
    }

    @Test
    @Tag("R-ACT-08")
    fun `no targeter — the mechanic runs for the subject of the event`() {
        harness.run("items:\n  - say{text=one}")

        harness.host.executed
            .single()
            .targets
            .shouldBeEmpty()
        harness.host.resolved.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-08")
    fun `a targeter with nobody — the action is skipped without a warning`() {
        harness.host.targets = emptyList()
        harness.run("items:\n  - say{text=one} @here{r=4}")

        harness.host.executed.shouldBeEmpty()
        harness.host.resolved
            .single()
            .args shouldBe mapOf("r" to 4.0)
        harness.warnings.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-08")
    fun `a targeter with subjects — the mechanic runs on them`() {
        harness.host.targets = listOf("Ann", "Bob")
        harness.run("items:\n  - say{text=one} @here{r=4}")

        harness.host.executed
            .single()
            .targets shouldBe listOf("Ann", "Bob")
        harness.host.resolved
            .single()
            .targeter shouldBe "here"
    }

    @Test
    @Tag("R-ACT-08")
    fun `a plan — only the handlers of the event run`() {
        val plan =
            harness.on(
                """
                on:
                  start:
                    - say{text=start}
                  finish:
                    - say{text=finish}
                """.trimIndent(),
            )

        harness.runtime.run(plan, harness.context(event = "finish"), harness.host)

        harness.host.executed.map { it.args["text"] } shouldBe listOf("finish")
    }

    @Test
    @Tag("R-ACT-09")
    fun `a mechanic that throws — QL-ACT-020 and the rest of the list runs`() {
        harness.host.failing += "say"
        harness.run(
            """
            items:
              - say{text=one}
              - sound{s=entity.generic.explode}
            """.trimIndent(),
        )

        harness.host.executed.map { it.mechanic } shouldBe listOf("sound")
        val found = harness.warnings.shouldHaveDiagnostic("QL-ACT-020", line = 2)
        found.message shouldContain "mechanic \"say\""
        found.message shouldContain "actions.yml:2:5"
        found.message shouldContain "made to fail"
    }

    @Test
    @Tag("R-ACT-09")
    fun `a mechanic that throws in a flow — the sibling action still runs`() {
        harness.host.failing += "say"
        harness.run(
            """
            items:
              - sequence:
                  - say{text=one}
                  - sound{s=entity.generic.explode}
            """.trimIndent(),
        )

        harness.host.executed.map { it.mechanic } shouldBe listOf("sound")
        harness.warnings.size shouldBe 1
    }

    @Test
    @Tag("R-ACT-07")
    fun `a substitution at run time — the value of the variable`() {
        harness.run(
            items("""say{text="hi {player} of {count}"}"""),
            harness.context(mapOf("player" to "Ann", "count" to 5)),
        )

        harness.host.executed
            .single()
            .args["text"] shouldBe "hi Ann of 5"
    }

    @Test
    @Tag("R-ACT-07")
    fun `a substitution without a value — the text stays as written`() {
        harness.run(items("""say{text="hi {player}"}"""), harness.context())

        harness.host.executed
            .single()
            .args["text"] shouldBe "hi {player}"
    }

    @Test
    @Tag("R-ACT-08")
    fun `the runtime from several threads — every context keeps its own values`() {
        val actions = harness.list(items("""say{text="hi {player}"} ?online > 1"""))
        val pool = Executors.newFixedThreadPool(THREADS)
        try {
            val work =
                List(THREADS * RUNS) { index ->
                    Callable {
                        val host = FakeActionHost(harness.clock)
                        val ctx = harness.context(mapOf("player" to "p$index", "online" to 5))
                        harness.runtime.run(actions, ctx, host)
                        host.executed.single().args["text"]
                    }
                }
            val texts = pool.invokeAll(work).map { it.get() }

            texts.toSet().size shouldBe work.size
            texts.first() shouldBe "hi p0"
        } finally {
            pool.shutdown()
        }
    }

    private companion object {
        const val THREADS = 8
        const val RUNS = 16
    }
}
