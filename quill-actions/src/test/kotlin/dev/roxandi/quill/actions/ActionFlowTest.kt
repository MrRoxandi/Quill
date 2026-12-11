package dev.roxandi.quill.actions

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class ActionFlowTest {
    private val harness = Harness()

    @Test
    @Tag("R-ACT-03")
    fun `sequence — the actions run in the order of the file`() {
        harness.run(
            """
            items:
              - sequence:
                  - say{text=one}
                  - say{text=two}
            """.trimIndent(),
        )

        harness.host.executed.map { it.args["text"] } shouldBe listOf("one", "two")
    }

    @Test
    @Tag("R-ACT-03")
    fun `delay inside a sequence — what follows it waits`() {
        harness.run(
            """
            items:
              - sequence:
                  - say{text=one}
                  - delay{t=2s}
                  - say{text=two}
            """.trimIndent(),
        )

        harness.host.executed.map { it.args["text"] } shouldBe listOf("one")
        harness.host.scheduled shouldBe 1

        harness.host.advance(2.seconds)

        harness.host.executed.map { it.args["text"] } shouldBe listOf("one", "two")
    }

    @Test
    @Tag("R-ACT-03")
    fun `random — a weight decides the choice`() {
        val yaml =
            """
            items:
              - random:
                  - weight: 1
                    do:
                      - say{text=light}
                  - weight: 3
                    do:
                      - say{text=heavy}
            """.trimIndent()

        val low = Harness()
        low.run(yaml, low.context(random = FixedRandom(0.0)))
        low.host.executed.map { it.args["text"] } shouldBe listOf("light")

        val high = Harness()
        high.run(yaml, high.context(random = FixedRandom(0.9)))
        high.host.executed.map { it.args["text"] } shouldBe listOf("heavy")
    }

    @Test
    @Tag("R-ACT-03")
    fun `a choice without a weight — the weight is one`() {
        val parsed =
            harness.single(
                """
                items:
                  - random:
                      - do:
                          - say{text=one}
                      - say{text=two}
                """.trimIndent(),
            )!!

        parsed.branches.map { it.weight } shouldBe listOf(1.0, 1.0)
        parsed.branches[1]
            .actions
            .single()
            .mechanic.name shouldBe "say"
    }

    @Test
    @Tag("R-ACT-03")
    fun `a random of one zero weight — nothing runs`() {
        harness.run(
            """
            items:
              - random:
                  - weight: 0
                    do:
                      - say{text=never}
            """.trimIndent(),
        )

        harness.host.executed.shouldBeEmpty()
        harness.codes shouldBe emptyList()
    }

    @Test
    @Tag("R-ACT-03")
    fun `chance 30 percent — do runs under the share and nothing above it`() {
        val yaml =
            """
            items:
              - chance: 30%
                do:
                  - say{text=lucky}
            """.trimIndent()

        val under = Harness()
        under.run(yaml, under.context(random = FixedRandom(0.1)))
        under.host.executed.map { it.args["text"] } shouldBe listOf("lucky")

        val over = Harness()
        over.run(yaml, over.context(random = FixedRandom(0.5)))
        over.host.executed.shouldBeEmpty()
        over.warnings.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-03")
    fun `repeat with every — one turn per period`() {
        harness.run(
            """
            items:
              - repeat:
                  times: 3
                  every: 1s
                do:
                  - say{text=turn}
            """.trimIndent(),
        )

        harness.codes shouldBe emptyList()
        harness.host.executed.size shouldBe 1
        harness.host.advance(1.seconds)
        harness.host.executed.size shouldBe 2
        harness.host.advance(1.seconds)
        harness.host.executed.size shouldBe 3
    }

    @Test
    @Tag("R-ACT-03")
    fun `repeat with a number of times beside it — the same turns`() {
        harness.run(
            """
            items:
              - repeat: 2
                every: 1s
                do:
                  - say{text=turn}
            """.trimIndent(),
        )

        harness.host.executed.size shouldBe 1
        harness.host.advance(1.seconds)
        harness.host.executed.size shouldBe 2
    }

    @Test
    @Tag("R-ACT-03")
    fun `if then else — the condition picks the branch`() {
        val actions =
            harness.list(
                """
                items:
                  - if: online > 1
                    then:
                      - say{text=many}
                    else:
                      - say{text=few}
                """.trimIndent(),
            )

        actions.single().otherwise.size shouldBe 1

        harness.runtime.run(actions, harness.context(mapOf("online" to 5)), harness.host)
        harness.host.executed.map { it.args["text"] } shouldBe listOf("many")

        val few = Harness()
        few.runtime.run(actions, few.context(mapOf("online" to 0)), few.host)
        few.host.executed.map { it.args["text"] } shouldBe listOf("few")
    }

    @Test
    @Tag("R-ACT-03")
    fun `an if without else — nothing to run when false`() {
        val actions =
            harness.list(
                """
                items:
                  - if: online > 1
                    then:
                      - say{text=many}
                """.trimIndent(),
            )

        actions.single().otherwise.shouldBeEmpty()
        harness.runtime.run(actions, harness.context(mapOf("online" to 0)), harness.host)
        harness.host.executed.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-03")
    fun `a guard and a delay on a flow — they belong to the whole flow`() {
        val parsed =
            harness.single(
                """
                items:
                  - sequence:
                      - say{text=one}
                    if: online > 1
                    delay: 1s
                """.trimIndent(),
            )!!

        parsed.condition!!.jexl shouldBe "(online > 1)"
        parsed.delay!!.toMillis() shouldBe 1_000
        parsed.branches
            .single()
            .actions.size shouldBe 1
    }

    @Test
    @Tag("R-ACT-03")
    fun `an unknown key of a flow — QL-ACT-001`() {
        harness
            .single(
                """
                items:
                  - sequence:
                      - say{text=one}
                    then:
                      - say{text=two}
                """.trimIndent(),
            ).shouldBeNull()

        harness.codes shouldBe listOf("QL-ACT-001")
    }

    @Test
    @Tag("R-ACT-03")
    fun `a flow without its body — QL-ACT-001`() {
        harness.single("items:\n  - chance: 30%").shouldBeNull()
        harness.codes shouldBe listOf("QL-ACT-001")

        val repeat = Harness()
        repeat.single("items:\n  - repeat: 2").shouldBeNull()
        repeat.codes shouldBe listOf("QL-ACT-001")

        val chooses = Harness()
        chooses.single("items:\n  - random: 3").shouldBeNull()
        chooses.codes shouldBe listOf("QL-ACT-001")
    }

    @Test
    @Tag("R-ACT-03")
    fun `random with no choice — QL-ACT-001, and no fake mechanic runs`() {
        harness.run("items:\n  - random: []")

        harness.codes shouldBe listOf("QL-ACT-001")
        harness.host.executed.shouldBeEmpty()
    }

    @Test
    @Tag("R-ACT-03")
    fun `a key of a repeat that is not times or every — QL-ACT-001 at the key`() {
        val typo =
            harness.single(
                """
                items:
                  - repeat: {times: 3, evry: 1s}
                    do:
                      - say{text=one}
                """.trimIndent(),
            )

        typo.shouldBeNull()
        harness.reports.single().message shouldBe "unknown key \"evry\" of repeat"
        harness.codes shouldBe listOf("QL-ACT-001")
    }

    @Test
    @Tag("R-ACT-03")
    fun `a repeat outside the limit — QL-ACT-001`() {
        harness
            .single(
                """
                items:
                  - repeat: 0
                    do:
                      - say{text=one}
                """.trimIndent(),
            ).shouldBeNull()
        harness.codes shouldBe listOf("QL-ACT-001")

        val many = Harness()
        many
            .single(
                """
                items:
                  - repeat: 101
                    do:
                      - say{text=one}
                """.trimIndent(),
            ).shouldBeNull()
        many.codes shouldBe listOf("QL-ACT-001")
    }

    @Test
    @Tag("R-ACT-03")
    fun `a bad weight — QL-ACT-001 at the weight`() {
        harness
            .single(
                """
                items:
                  - random:
                      - weight: -1
                        do:
                          - say{text=one}
                """.trimIndent(),
            ).shouldBeNull()

        harness.diagnostics.diagnostics
            .single()
            .message shouldBe "a weight is a number from 0"
    }

    @Test
    @Tag("R-ACT-03")
    fun `nested repeats past the action limit — one QL-ACT-001, at once`() {
        val harness = Harness()
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10)) {
            harness.single(nestedRepeats(listOf(100, 100, 100))).shouldBeNull()
        }
        harness.codes shouldBe listOf("QL-ACT-001")
    }

    @Test
    @Tag("R-ACT-03")
    fun `nested repeats within the action limit — built as written`() {
        val harness = Harness()
        harness.single(nestedRepeats(listOf(10, 10))).shouldNotBeNull()
        harness.codes shouldBe emptyList()
    }
}

// The YAML of nested `repeat`s, one action in the innermost: each level is indented four columns further.
private fun nestedRepeats(counts: List<Int>): String =
    buildString {
        appendLine("items:")
        counts.forEachIndexed { depth, count ->
            appendLine(" ".repeat(2 + 4 * depth) + "- repeat: $count")
            appendLine(" ".repeat(4 + 4 * depth) + "do:")
        }
        appendLine(" ".repeat(2 + 4 * counts.size) + "- say{text=one}")
    }
