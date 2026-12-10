package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.YamlLoader
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val FILE = "curves.yml"

// A block list whose third point goes back.
private val LISTED =
    """
    - [0, 1]
    - [2, 1]
    - [1, 0]
    """.trimIndent()

private fun node(yaml: String): RawNode = requireNotNull(YamlLoader.load(FILE, yaml).root) { "no document in $yaml" }

private fun curve(yaml: String): Curve {
    val sink = DiagnosticSink()
    return requireNotNull(Curve.parse(node(yaml), sink)) { "cannot parse $yaml: ${sink.diagnostics}" }
}

@Tag("R-EXP-09")
class CurveTest {
    private val lay = curve("[[0.0, 1.0], [0.5, 0.8], [1.0, 0.0]]")

    @Test
    fun `x on a point — the y of that point`() {
        lay.at(0.0) shouldBe 1.0
        lay.at(0.5) shouldBe 0.8
        lay.at(1.0) shouldBe 0.0
    }

    @Test
    fun `x between two points — linear between them`() {
        lay.at(0.25) shouldBe 0.9
        lay.at(0.75) shouldBe 0.4
    }

    @Test
    fun `x before the first or after the last point — the value of that point`() {
        lay.at(-5.0) shouldBe 1.0
        lay.at(Double.NEGATIVE_INFINITY) shouldBe 1.0
        lay.at(7.0) shouldBe 0.0
        lay.at(Double.POSITIVE_INFINITY) shouldBe 0.0
    }

    @Test
    fun `huge y values — a finite result`() {
        curve("[[0, -1e308], [2, 1e308]]").at(1.0) shouldBe 0.0
    }

    @Test
    fun `x is not a number — an exception`() {
        shouldThrow<IllegalArgumentException> { lay.at(Double.NaN) }
    }

    @Test
    @Tag("R-VAL-01")
    fun `a formatted curve parsed back — an equal curve`() {
        listOf("[[0, 1], [0.5, 0.8], [1, 0]]", "[[-2, -0.25], [1.0E20, 3]]").forEach { yaml ->
            withClue(yaml) {
                val parsed = curve(yaml)
                curve(parsed.format()) shouldBe parsed
                CurveValueType.parse(node(CurveValueType.format(parsed)), DiagnosticSink()) shouldBe parsed
                parsed.toString() shouldBe parsed.format()
                parsed.hashCode() shouldBe curve(parsed.format()).hashCode()
            }
        }
        lay.format() shouldBe "[[0, 1], [0.5, 0.8], [1, 0]]"
        lay.points shouldBe listOf(0.0 to 1.0, 0.5 to 0.8, 1.0 to 0.0)
        (lay == curve("[[0, 1], [1, 0]]")) shouldBe false
        (lay.equals("x")) shouldBe false
    }

    @Test
    @Tag("R-VAL-06")
    fun `a wrong curve — QL-CFG-021 at the offending node with an example`() {
        // The yaml, the line and the column of the node that is wrong.
        val cases =
            listOf(
                Triple("[[0, 1]]", 1, 1),
                Triple("[]", 1, 1),
                Triple("x", 1, 1),
                Triple("{a: 1}", 1, 1),
                Triple("[[0, 1], [1]]", 1, 10),
                Triple("[[0, 1], [1, 2, 3]]", 1, 10),
                Triple("[[0, 1], [a, 2]]", 1, 10),
                Triple("[[0, 1], [1, [2]]]", 1, 10),
                Triple("[[0, 1], 5]", 1, 10),
                Triple("[[0, 1], [0, 2]]", 1, 10),
                Triple("[[1, 1], [0, 2]]", 1, 10),
                Triple(LISTED, 3, 3),
            )
        for ((yaml, line, column) in cases) {
            withClue(yaml) {
                val sink = DiagnosticSink()

                Curve.parse(node(yaml), sink) shouldBe null

                val diagnostic = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", line, column, FILE)
                diagnostic.severity shouldBe Severity.ERROR
                diagnostic.hint.orEmpty() shouldContain "for example: [[0, 1]"
                sink.diagnostics.size shouldBe 1
            }
        }
    }

    @Test
    fun `x that does not grow — the message names both values`() {
        val sink = DiagnosticSink()

        Curve.parse(node("[[1, 1], [0.5, 2]]"), sink)

        sink.diagnostics.single().message shouldContain "0.5 comes after 1.0"
    }

    @Test
    fun `the registry — curve is a built-in type`() {
        ValueRegistry()["curve"] shouldBe CurveValueType
        ValueRegistry().curve shouldBe CurveValueType
        CurveValueType.schema.type shouldBe "array"
    }

    @Test
    fun `a map of named curves — every good curve by name, config-version skipped`() {
        val sink = DiagnosticSink()
        val yaml =
            """
            config-version: 1
            lay_by_hunger: [[0, 1], [1, 0]]
            _flee2: [[0, 0], [10, 1]]
            """.trimIndent()

        val curves = Curve.parseNamed(node(yaml), sink)

        sink.diagnostics.shouldHaveNoDiagnostics()
        curves.keys shouldBe setOf("lay_by_hunger", "_flee2")
        curves.getValue("_flee2").at(5.0) shouldBe 0.5
    }

    @Test
    fun `a bad name or a bad curve in the map — QL-CFG-021, only that one is left out`() {
        val sink = DiagnosticSink()
        val yaml =
            """
            good: [[0, 1], [1, 0]]
            Bad: [[0, 1], [1, 0]]
            2nd: [[0, 1], [1, 0]]
            short: [[0, 1]]
            """.trimIndent()

        val curves = Curve.parseNamed(node(yaml), sink)

        curves.keys shouldBe setOf("good")
        sink.diagnostics.size shouldBe 3
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", 2, 1, FILE).hint shouldBe "for example: lay_by_hunger"
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", 3, 1, FILE)
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", 4, 8, FILE)
    }

    @Test
    fun `a file of curves that is not a map — QL-CFG-021 and no curves`() {
        val sink = DiagnosticSink()

        Curve.parseNamed(node("[[0, 1], [1, 0]]"), sink) shouldBe emptyMap()

        val diagnostic = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", 1, 1, FILE)
        diagnostic.hint.orEmpty() shouldContain "lay_by_hunger"
    }
}
