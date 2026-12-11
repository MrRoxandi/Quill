package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.YamlLoader
import dev.roxandi.quill.core.value.Curve
import dev.roxandi.quill.testkit.VirtualClock
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private fun curves(yaml: String): Map<String, Curve> {
    val sink = DiagnosticSink()
    return Curve.parseNamed(requireNotNull(YamlLoader.load("curves.yml", yaml).root), sink).also {
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}

@Tag("R-EXP-09")
class CurveFunctionTest {
    private val diagnostics = DiagnosticSink()
    private val asked = FakeContext(mapOf("need" to 0.25))

    private fun compiler(curves: Map<String, Curve>): ExpressionCompiler {
        val scope =
            ExprScope().apply {
                variable("need", Double::class)
                curves(curves)
            }
        return ExpressionCompiler(scope, VirtualClock()) { error("no evaluation may fail: $it") }
    }

    private val compiler = compiler(curves("lay_by_hunger: [[0, 1], [0.5, 0.8], [1, 0]]\nin: [[0, 0], [1, 1]]\n"))

    @Test
    fun `a curve in a formula — the value of the curve, computed without the context`() {
        val formula = compiler.formula("curve(lay_by_hunger, need) * 2", AT, diagnostics)

        diagnostics.diagnostics.shouldHaveNoDiagnostics()
        formula.shouldNotBeNull().evaluate(asked, -1.0) shouldBe 1.8
        asked.asked shouldBe listOf("need")
    }

    @Test
    fun `a curve in a condition with a quoted name and a nested argument — evaluated`() {
        val condition = compiler.condition("curve('in', need * 2) = 0.5", AT, diagnostics)

        diagnostics.diagnostics.shouldHaveNoDiagnostics()
        condition.shouldNotBeNull().test(asked) shouldBe true
    }

    @Test
    fun `an unknown curve name — QL-EXP-002 with a hint`() {
        compiler.formula("curve(lay_by_hungr, need)", AT, diagnostics) shouldBe null

        val diagnostic = diagnostics.diagnostics.shouldHaveDiagnostic("QL-EXP-002", AT.line, AT.column, AT.file)
        diagnostic.hint shouldBe "did you mean \"lay_by_hunger\"?"
    }

    @Test
    fun `no curves at all — every name is QL-EXP-002`() {
        compiler(emptyMap()).formula("curve(lay_by_hunger, need)", AT, diagnostics) shouldBe null

        diagnostics.diagnostics.shouldHaveDiagnostic("QL-EXP-002", AT.line, AT.column, AT.file).hint shouldBe null
    }

    @Test
    fun `a curve named by a keyword written bare — QL-EXP-003, it needs quotes`() {
        compiler.formula("curve(in, need)", AT, diagnostics) shouldBe null

        diagnostics.diagnostics.shouldHaveDiagnostic("QL-EXP-003", AT.line, AT.column, AT.file)
    }

    @Test
    fun `a curve without x — QL-EXP-003`() {
        compiler.formula("curve(lay_by_hunger)", AT, diagnostics) shouldBe null

        diagnostics.diagnostics.shouldHaveDiagnostic("QL-EXP-003", AT.line, AT.column, AT.file)
    }

    @Test
    fun `curves registered twice or over a function named curve — an error at registration`() {
        val scope = ExprScope().apply { curves(emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) { scope.curves(emptyMap()) }
        val taken = ExprScope().apply { function("curve", returns = Double::class) }
        assertThrows(IllegalArgumentException::class.java) { taken.curves(emptyMap()) }
    }

    @Test
    fun `a copy of the scope — keeps the curves`() {
        val scope = ExprScope().apply { curves(curves("flat: [[0, 3], [1, 3]]")) }

        val formula = ExpressionCompiler(scope.copy(), VirtualClock()) {}.formula("curve(flat, 5)", AT, diagnostics)

        formula.shouldNotBeNull().evaluate(FakeContext(), -1.0) shouldBe 3.0
    }
}
