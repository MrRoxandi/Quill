package dev.roxandi.quill.actions

import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos

// A word of an action string: a mechanic, a targeter or an event, also namespaced (`shop:open`).
internal val WORD = Regex("[A-Za-z0-9_.:-]+")

private val ARG_NAME = Regex("[A-Za-z0-9_.-]+")

// `delay{2s}`, `delay{t=2s}` or `delay{time=2s}`, a line of its own that moves what follows it.
internal val DELAY = Regex("""\s*delay\{\s*(?:time\s*=\s*|t\s*=\s*)?([^}\s]+)\s*}\s*""")

private const val SHOWN_TEXT = 60

/** [text] cut to a length that keeps a message readable. */
internal fun shorten(text: String): String = if (text.length > SHOWN_TEXT) text.take(SHOWN_TEXT) + "…" else text

/** How [node] looks in a message: its text, or a word for a collection. */
internal fun describe(node: RawNode): String =
    when (node) {
        is ScalarNode -> "\"${shorten(node.value)}\""
        is ListNode -> "a list"
        else -> "a map"
    }

/** A hint that lists what a registry knows, such as `registered: sound, say`; null when it knows nothing. */
internal fun listHint(names: Collection<String>): String? =
    names.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(", ", prefix = "registered: ")

/** One argument of a word, with the place of its name and its value. */
public class ActionArgument(
    public val name: String,
    public val value: RawNode,
    public val keyAt: SourcePos,
)

internal typealias Arg = ActionArgument
internal typealias Line = ActionLine

/** A line of an action string inside one YAML scalar: a position is the column of the scalar plus an offset. */
public class ActionLine(
    public val text: String,
    public val base: SourcePos,
) {
    public fun at(offset: Int): SourcePos = SourcePos(base.file, base.line, base.column + offset)

    public fun wordAt(offset: Int): MatchResult? = WORD.matchAt(text, offset)

    public fun skipSpaces(offset: Int): Int {
        var i = offset
        while (i < text.length && text[i] == ' ') i++
        return i
    }

    /** The index just after the `}` that matches the `{` at [open]. */
    public fun closing(open: Int): Int? {
        var depth = 0
        var quote: Char? = null
        for (i in open until text.length) {
            val c = text[i]
            when {
                quote != null -> {
                    if (c == quote) quote = null
                }

                c == '\'' || c == '"' -> {
                    quote = c
                }

                c == '{' -> {
                    depth++
                }

                c == '}' -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
        }
        return null
    }

    /**
     * The arguments between [from] and [to], split at commas outside brackets and quotes. Null and one diagnostic on a
     * broken one; the diagnostic points at the broken part.
     */
    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    public fun arguments(
        from: Int,
        to: Int,
        wrong: (SourcePos, String) -> Unit,
    ): List<ActionArgument>? {
        if (text.substring(from, to).isBlank()) return emptyList()
        val args = ArrayList<Arg>()
        var start = from
        var depth = 0
        var quote: Char? = null
        for (i in from..to) {
            val c = if (i == to) ',' else text[i]
            when {
                quote != null -> {
                    if (c == quote) quote = null
                }

                c == '\'' || c == '"' -> {
                    quote = c
                }

                c == '[' || c == '{' || c == '(' -> {
                    depth++
                }

                c == ']' || c == '}' || c == ')' -> {
                    depth--
                }

                c == ',' && depth == 0 -> {
                    val arg = argument(start, i, wrong) ?: return null
                    args += arg
                    start = i + 1
                }
            }
            if (depth < 0) {
                wrong(at(i), "unbalanced brackets")
                return null
            }
        }
        if (depth != 0 || quote != null) {
            wrong(at(start), "unbalanced brackets or quotes")
            return null
        }
        return args
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun argument(
        from: Int,
        to: Int,
        wrong: (SourcePos, String) -> Unit,
    ): Arg? {
        var keyStart = from
        while (keyStart < to && text[keyStart] == ' ') keyStart++
        var keyEnd = keyStart
        while (keyEnd < to && text[keyEnd] != '=' && text[keyEnd] != ' ') keyEnd++
        while (keyEnd < to && text[keyEnd] == ' ') keyEnd++
        if (keyEnd >= to || text[keyEnd] != '=') {
            wrong(at(keyStart), "an argument is written as name=value")
            return null
        }
        val name = text.substring(keyStart, keyEnd)
        if (!ARG_NAME.matches(name)) {
            wrong(at(keyStart), "not an argument name: $name")
            return null
        }
        var valueStart = keyEnd + 1
        while (valueStart < to && text[valueStart] == ' ') valueStart++
        var valueEnd = to
        while (valueEnd > valueStart && text[valueEnd - 1] == ' ') valueEnd--
        if (valueStart == valueEnd) {
            wrong(at(valueStart), "argument $name has no value")
            return null
        }
        var value = text.substring(valueStart, valueEnd)
        val quote = value.first().takeIf { (it == '\'' || it == '"') && value.length > 1 && value.last() == it }
        if (quote != null) {
            valueStart++
            value = value.substring(1, value.length - 1)
        }
        return Arg(name, ScalarNode(value, typeOf(value), at(valueStart)), at(keyStart))
    }
}

/** The YAML type a piece of a word has, so that a value type reads it the same way as in a file. */
internal fun typeOf(text: String): ScalarType =
    when {
        text == "true" || text == "false" -> ScalarType.BOOL
        text.toLongOrNull() != null -> ScalarType.INT
        text.toDoubleOrNull() != null -> ScalarType.FLOAT
        else -> ScalarType.STRING
    }
