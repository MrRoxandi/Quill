package dev.roxandi.quill.core

/** How serious a diagnostic is: an error makes the content unusable, a warning is shown and the rest loads. */
public enum class Severity {
    ERROR,
    WARNING,
}

/**
 * Every diagnostic code of the library, with the level and the meaning of `docs/SPEC.md` §9. Codes are never reused
 * for another meaning.
 */
public enum class DiagnosticCode(
    public val id: String,
    public val severity: Severity,
) {
    /** The file is not valid YAML. */
    YAML_SYNTAX("QL-CFG-001", Severity.ERROR),

    /** The `id:` key of a file does not match the path of that file. */
    ID_MISMATCH("QL-CFG-002", Severity.ERROR),

    /** A content pack is not loaded because a pack it requires is absent. */
    PACK_REQUIRES("QL-CFG-040", Severity.ERROR),
}

/** A problem in a config: [message] and [hint] are in English, a consumer may translate them by [code]. */
public data class Diagnostic(
    public val code: DiagnosticCode,
    public val message: String,
    public val pos: SourcePos,
    public val hint: String? = null,
) {
    /** The level of [code]. */
    public val severity: Severity
        get() = code.severity
}

/** The place where a loader, a resolver or a compiler reports what it found wrong. */
public class DiagnosticSink {
    private val reported = ArrayList<Diagnostic>()

    /** Everything reported so far, in the order it was reported. */
    public val diagnostics: List<Diagnostic>
        get() = reported

    /** Reports one problem. */
    public fun report(diagnostic: Diagnostic) {
        reported += diagnostic
    }

    /** Reports every problem of [diagnostics]. */
    public fun report(diagnostics: Iterable<Diagnostic>) {
        reported += diagnostics
    }

    /** Whether at least one error was reported: such content must not replace the current one (R-CFG-10). */
    public fun hasErrors(): Boolean = reported.any { it.severity == Severity.ERROR }
}
