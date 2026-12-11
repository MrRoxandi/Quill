package dev.roxandi.quill.core

/** How serious a diagnostic is: an error makes the content unusable, a warning is shown and the rest loads. */
public enum class Severity {
    ERROR,
    WARNING,
}

/**
 * The code of a diagnostic: one of the library's [DiagnosticCode], or a code of the consumer, such as an enum of
 * `MN-…` codes, reported into the same [DiagnosticSink]. A consumer's [id] must not start with `QL-`.
 */
public interface Code {
    /** The code as it is shown, such as `QL-CFG-021`. */
    public val id: String

    /** The level of every diagnostic with this code. */
    public val severity: Severity
}

/**
 * Every diagnostic code of the library, with the level and the meaning of `docs/SPEC.md` §9. Codes are never reused
 * for another meaning.
 */
public enum class DiagnosticCode(
    override val id: String,
    override val severity: Severity,
) : Code {
    /** The file is not valid YAML. */
    YAML_SYNTAX("QL-CFG-001", Severity.ERROR),

    /** The `id:` key of a file does not match the path of that file. */
    ID_MISMATCH("QL-CFG-002", Severity.ERROR),

    /** Two files of one category have the same id; the later one is left out. */
    DUPLICATE_ID("QL-CFG-003", Severity.ERROR),

    /** A content pack is not loaded because a pack it requires is absent. */
    PACK_REQUIRES("QL-CFG-040", Severity.ERROR),

    /** The `pack.yml` of a content pack is not valid, so the pack is not loaded. */
    PACK_INVALID("QL-CFG-041", Severity.ERROR),

    /** Templates that extend each other form a cycle. */
    EXTENDS_CYCLE("QL-CFG-010", Severity.ERROR),

    /** A `${param}` of a template is not declared by that template. */
    UNKNOWN_PARAM("QL-CFG-011", Severity.ERROR),

    /** A template named by `extends` was not found. */
    TEMPLATE_NOT_FOUND("QL-CFG-012", Severity.ERROR),

    /** A path operation names a path that the tree does not have. */
    PATH_NOT_FOUND("QL-CFG-015", Severity.ERROR),

    /** A merge suffix is written on a key that the parent does not have. */
    SUFFIX_WITHOUT_PARENT("QL-CFG-013", Severity.WARNING),

    /** A parameter that only a child declares is used nowhere in the chain: most likely a misspelled name. */
    UNUSED_PARAM("QL-CFG-014", Severity.WARNING),

    /** A key is not known to the schema of its section. */
    UNKNOWN_KEY("QL-CFG-020", Severity.WARNING),

    /** A value does not match the type of its key. */
    VALUE_TYPE("QL-CFG-021", Severity.ERROR),

    /** A key that the schema marks as required is absent. */
    REQUIRED_KEY("QL-CFG-022", Severity.ERROR),

    /** A range starts after its end. */
    RANGE_ORDER("QL-CFG-023", Severity.ERROR),

    /** A cron expression is not valid. */
    CRON("QL-CFG-024", Severity.ERROR),

    /** A section holds none or several of the keys of which it takes exactly one. */
    EXACTLY_ONE("QL-CFG-025", Severity.ERROR),

    /** A key needs a feature that the consumer does not have. */
    FEATURE_UNAVAILABLE("QL-CFG-030", Severity.WARNING),

    /** A pack patch names a file that the content has none of, so it was never applied. */
    PATCH_UNMATCHED("QL-CFG-042", Severity.ERROR),

    /** A config migration failed and the file was left untouched. */
    MIGRATION_FAILED("QL-CFG-050", Severity.ERROR),

    /** An expression names an unknown function or variable. */
    EXPR_UNKNOWN_NAME("QL-EXP-001", Severity.ERROR),

    /** An expression argument is outside the set the consumer declared. */
    EXPR_ARGUMENT_NOT_ALLOWED("QL-EXP-002", Severity.ERROR),

    /** An expression passes the wrong number or type of arguments. */
    EXPR_ARGUMENT_TYPE("QL-EXP-003", Severity.ERROR),

    /** An expression gives another type than the one expected. */
    EXPR_RESULT_TYPE("QL-EXP-004", Severity.ERROR),

    /** An expression uses a construct that the sandbox forbids. */
    EXPR_FORBIDDEN("QL-EXP-010", Severity.ERROR),

    /** An expression does not parse. */
    EXPR_SYNTAX("QL-EXP-005", Severity.ERROR),

    /** An expression failed at evaluation; reported at most once a minute per expression. */
    EXPR_EVALUATION("QL-EXP-020", Severity.WARNING),

    /** An action string does not parse. */
    ACTION_SYNTAX("QL-ACT-001", Severity.ERROR),

    /** An action string names an unknown event, mechanic or targeter. */
    ACTION_UNKNOWN_WORD("QL-ACT-011", Severity.ERROR),

    /** An argument of a mechanic, a targeter or an event is not valid. */
    ACTION_ARGUMENT("QL-ACT-012", Severity.ERROR),

    /** A variable is not available in this event. */
    ACTION_VARIABLE("QL-ACT-013", Severity.ERROR),

    /** A `{placeholder}` of an action string is unknown. */
    ACTION_PLACEHOLDER("QL-ACT-014", Severity.ERROR),

    /** A mechanic threw while running; reported with the mechanic name and the position. */
    ACTION_FAILED("QL-ACT-020", Severity.WARNING),
}

/** A problem in a config: [message] and [hint] are in English, a consumer may translate them by [code]. */
public data class Diagnostic(
    public val code: Code,
    public val message: String,
    public val pos: SourcePos,
    public val hint: String? = null,
) {
    init {
        // The QL- codes belong to the library (docs/SPEC.md §9): a consumer code there would mean two things.
        require(code is DiagnosticCode || !code.id.startsWith("QL-")) { "${code.id}: QL- codes are the library's" }
    }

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
