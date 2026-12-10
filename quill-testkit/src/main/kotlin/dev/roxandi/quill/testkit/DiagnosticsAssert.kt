package dev.roxandi.quill.testkit

import dev.roxandi.quill.core.Diagnostic

/**
 * Asserts that the diagnostics contain [code], optionally at [line], [column] and [file], and returns the one found.
 * The failure lists everything that was actually reported.
 */
public fun List<Diagnostic>.shouldHaveDiagnostic(
    code: String,
    line: Int? = null,
    column: Int? = null,
    file: String? = null,
): Diagnostic {
    val found =
        firstOrNull {
            it.code.id == code &&
                (file == null || it.pos.file == file) &&
                (line == null || it.pos.line == line) &&
                (column == null || it.pos.column == column)
        }
    if (found != null) return found
    val where =
        listOfNotNull(
            file?.let { "file $it" },
            line?.let { "line $it" },
            column?.let { "column $it" },
        )
    val expected = if (where.isEmpty()) code else "$code at ${where.joinToString(", ")}"
    throw AssertionError("expected $expected, but got: ${describe()}")
}

/** Asserts that nothing was reported, and returns the empty list to continue with. */
public fun List<Diagnostic>.shouldHaveNoDiagnostics(): List<Diagnostic> {
    if (isNotEmpty()) throw AssertionError("expected no diagnostics, but got: ${describe()}")
    return this
}

private fun List<Diagnostic>.describe(): String =
    if (isEmpty()) {
        "no diagnostics"
    } else {
        joinToString("; ") { "${it.code.id} at ${it.pos}: ${it.message}" }
    }
