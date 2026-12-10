package dev.roxandi.quill.actions

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.ValueType

/** A mechanic with the definition it was checked against, and the index of the line just after it. */
internal class MechanicCall(
    val definition: MechanicDef,
    val call: CompiledCall,
    val end: Int,
)

/**
 * The words of an action string — a mechanic, a targeter or an event — read with their arguments and checked against
 * the registry (R-ACT-01, R-ACT-05). Every mistake is a diagnostic at the word it belongs to, never an exception.
 *
 * [declares] is the vocabulary of the `{name}` substitutions of R-ACT-07 of what is being compiled.
 */
@Suppress("TooManyFunctions")
internal class CallParser(
    private val registry: ActionRegistry,
    private val sink: DiagnosticSink,
    private val declares: (String) -> Boolean,
) {
    /** The mechanic at [start] of [line], such as `sound{s=…}`. */
    @Suppress("ReturnCount")
    fun mechanic(
        line: Line,
        start: Int,
    ): MechanicCall? {
        val from = line.skipSpaces(start)
        val match = line.wordAt(from) ?: return wrong(line.at(from), "expected a mechanic")
        val definition = definition(match.value, line.at(from)) ?: return null
        val head = braces(line, match.range.last + 1, definition.args) ?: return null
        return MechanicCall(definition, CompiledCall(definition.name, head.first, line.at(from)), head.second)
    }

    /** The mechanic named by the `mechanic:` key of the long form (R-ACT-02). */
    fun mechanic(
        name: String,
        at: SourcePos,
    ): MechanicDef? = definition(name, at)

    /** The targeter at [start] of [line], the `@` already skipped. */
    @Suppress("ReturnCount")
    fun targeter(
        line: Line,
        start: Int,
    ): Pair<CompiledCall, Int>? {
        val from = line.skipSpaces(start)
        val match = line.wordAt(from) ?: return wrong(line.at(from), "expected a targeter")
        val definition =
            registry.targeter(match.value)
                ?: return unknown("targeter", match.value, line.at(from), registry.targeterNames)
        val head = braces(line, match.range.last + 1, definition.args) ?: return null
        return CompiledCall(definition.name, head.first, line.at(from)) to head.second
    }

    /** The event written by a key of the `on:` block, with the definition that decides the vocabulary of its rules. */
    @Suppress("ReturnCount")
    fun event(line: Line): Pair<EventDef, CompiledCall>? {
        val start = line.skipSpaces(0)
        val match = line.wordAt(start) ?: return wrong(line.at(start), "expected an event")
        val definition =
            registry.event(match.value) ?: return unknown("event", match.value, line.at(start), registry.eventNames)
        val known = { name: String -> declares(name) || name in definition.provides }
        val head = braces(line, match.range.last + 1, definition.args, known) ?: return null
        val rest = line.skipSpaces(head.second)
        if (rest < line.text.length) {
            return wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\" after the event")
        }
        return definition to CompiledCall(definition.name, head.first, line.at(start))
    }

    /** The checked arguments of a word; a wrong one is `QL-ACT-012` at the argument (R-ACT-05). */
    fun arguments(
        args: List<Arg>,
        fields: Map<String, ValueType<*>>,
        known: (String) -> Boolean = declares,
    ): Map<String, Any> {
        val result = LinkedHashMap<String, Any>()
        args.forEach { arg ->
            val type = fields[arg.name]
            if (type == null) {
                sink.report(
                    Diagnostic(
                        DiagnosticCode.ACTION_ARGUMENT,
                        "unknown argument \"${shorten(arg.name)}\"",
                        arg.keyAt,
                        listHint(fields.keys),
                    ),
                )
            } else {
                value(arg.value, type, DiagnosticCode.ACTION_ARGUMENT, known)?.let { result[arg.name] = it }
            }
        }
        return result
    }

    /**
     * [node] read as [type]; a wrong one is [code] at the node, and a text keeps its `{name}` substitutions, which are
     * checked at once against [known] (`QL-ACT-014`, R-ACT-07).
     */
    fun value(
        node: RawNode,
        type: ValueType<*>,
        code: DiagnosticCode,
        known: (String) -> Boolean = declares,
    ): Any? {
        val parsed = type.parse(node, DiagnosticSink())
        if (parsed == null) {
            sink.report(
                Diagnostic(code, "expected a ${type.name}, got ${describe(node)}", node.pos, type.schema.description),
            )
        } else if (parsed is String) {
            placeholders(parsed, node.pos, known)
        }
        return parsed
    }

    fun wrong(
        at: SourcePos,
        message: String,
    ): Nothing? {
        sink.report(Diagnostic(DiagnosticCode.ACTION_SYNTAX, message, at))
        return null
    }

    /** A word that exists but does not fit here, such as a targeter the mechanic refuses (R-ACT-05). */
    fun refused(
        at: SourcePos,
        message: String,
        hint: String?,
    ): Nothing? {
        sink.report(Diagnostic(DiagnosticCode.ACTION_UNKNOWN_WORD, message, at, hint))
        return null
    }

    fun missing(
        at: SourcePos,
        name: String,
    ): Nothing? {
        sink.report(Diagnostic(DiagnosticCode.ACTION_SYNTAX, "missing \"$name\"", at))
        return null
    }

    private fun definition(
        name: String,
        at: SourcePos,
    ): MechanicDef? = registry.mechanic(name) ?: unknown("mechanic", name, at, registry.mechanicNames)

    private fun unknown(
        kind: String,
        name: String,
        at: SourcePos,
        names: Collection<String>,
    ): Nothing? {
        sink.report(
            Diagnostic(DiagnosticCode.ACTION_UNKNOWN_WORD, "unknown $kind \"${shorten(name)}\"", at, listHint(names)),
        )
        return null
    }

    // The arguments in braces that end at [end], and the index after the closing brace.
    @Suppress("ReturnCount")
    private fun braces(
        line: Line,
        end: Int,
        fields: Map<String, ValueType<*>>,
        known: (String) -> Boolean = declares,
    ): Pair<Map<String, Any>, Int>? {
        if (end >= line.text.length || line.text[end] != '{') return emptyMap<String, Any>() to end
        val close = line.closing(end) ?: return wrong(line.at(end), "unbalanced {")
        val args = line.arguments(end + 1, close - 1) { at, message -> wrong(at, message) } ?: return null
        return arguments(args, fields, known) to close
    }

    private fun placeholders(
        text: String,
        at: SourcePos,
        known: (String) -> Boolean,
    ) {
        PLACEHOLDER.findAll(text).forEach { match ->
            val name = match.groupValues[1]
            if (!known(name) && !known(name.substringBefore('.'))) {
                sink.report(
                    Diagnostic(
                        DiagnosticCode.ACTION_PLACEHOLDER,
                        "unknown substitution \"{$name}\"",
                        SourcePos(at.file, at.line, at.column + match.range.first),
                        "a substitution reads a variable of the scope or of the event",
                    ),
                )
            }
        }
    }
}
