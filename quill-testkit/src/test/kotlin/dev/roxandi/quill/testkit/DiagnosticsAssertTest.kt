package dev.roxandi.quill.testkit

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class DiagnosticsAssertTest {
    private val broken =
        Diagnostic(
            DiagnosticCode.YAML_SYNTAX,
            "a mapping is not allowed here",
            SourcePos("things/box.yml", 4, 3),
            "quote the value",
        )

    @Test
    fun `a diagnostic is found by code, file, line and column`() {
        val all = listOf(broken)

        all.shouldHaveDiagnostic("QL-CFG-001") shouldBe broken
        all.shouldHaveDiagnostic("QL-CFG-001", line = 4) shouldBe broken
        all.shouldHaveDiagnostic("QL-CFG-001", column = 3, file = "things/box.yml") shouldBe broken
        broken.severity shouldBe Severity.ERROR
    }

    @Test
    fun `a missing diagnostic fails and lists what was reported`() {
        val byCode = shouldThrow<AssertionError> { listOf(broken).shouldHaveDiagnostic("QL-CFG-020") }
        byCode.message!! shouldContain "expected QL-CFG-020"
        byCode.message!! shouldContain "QL-CFG-001 at things/box.yml:4:3"

        val byPlace = shouldThrow<AssertionError> { listOf(broken).shouldHaveDiagnostic("QL-CFG-001", line = 5) }
        byPlace.message!! shouldContain "QL-CFG-001 at line 5"

        val nothing = shouldThrow<AssertionError> { emptyList<Diagnostic>().shouldHaveDiagnostic("QL-CFG-001") }
        nothing.message!! shouldContain "no diagnostics"
    }

    @Test
    fun `no diagnostics asserts an empty list`() {
        emptyList<Diagnostic>().shouldHaveNoDiagnostics() shouldBe emptyList()

        val error = shouldThrow<AssertionError> { listOf(broken).shouldHaveNoDiagnostics() }
        error.message!! shouldContain "expected no diagnostics"
    }
}
