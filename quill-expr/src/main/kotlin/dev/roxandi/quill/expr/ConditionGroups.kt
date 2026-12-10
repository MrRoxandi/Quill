package dev.roxandi.quill.expr

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos

/**
 * The condition forms of R-EXP-08: a list of conditions is their conjunction, and the map keys `all`, `any` and `not`
 * are the logical groups. Every part is parsed into one plan, so the whole group is one JEXL expression and its
 * `&&`/`||` keep the short-circuit of JEXL. An empty list and `all: []` constrain nothing; `any: []` is never taken.
 *
 * shortcut: a malformed condition group is reported as QL-CFG-021, a dedicated code needs a SPEC change.
 */
internal class ConditionGroups(
    private val translator: ShorthandTranslator,
) {
    fun compile(
        node: RawNode,
        diagnostics: DiagnosticSink,
    ): Translation? {
        val accesses = ArrayList<Access>()
        val (text, code) = part(node, accesses, diagnostics) ?: return null
        return Translation("($text)", "($code)", accesses)
    }

    private fun part(
        node: RawNode,
        accesses: MutableList<Access>,
        diagnostics: DiagnosticSink,
    ): Pair<String, String>? =
        when (node) {
            is ScalarNode -> {
                scalar(node, accesses, diagnostics)
            }

            is ListNode -> {
                joined(node.items, "&&", "true", accesses, diagnostics)
            }

            is MapNode -> {
                group(node, accesses, diagnostics)
            }
        }

    private fun scalar(
        node: ScalarNode,
        accesses: MutableList<Access>,
        diagnostics: DiagnosticSink,
    ): Pair<String, String>? =
        try {
            val term = translator.parse(node.value, ExprType.BOOL, accesses)
            term.text to term.flag()
        } catch (e: ExprException) {
            report(e, node.value, node.pos, diagnostics)
            null
        }

    private fun joined(
        items: List<RawNode>,
        joiner: String,
        empty: String,
        accesses: MutableList<Access>,
        diagnostics: DiagnosticSink,
    ): Pair<String, String>? {
        val parts = ArrayList<Pair<String, String>>()
        // A group of nothing constrains nothing, and a choice of nothing is never taken.
        if (items.isEmpty()) parts += empty to empty
        for (item in items) parts += part(item, accesses, diagnostics) ?: return null
        return parts.joinToString(" $joiner ") { "(${it.first})" } to
            parts.joinToString(" $joiner ") { "(${it.second})" }
    }

    private fun group(
        node: MapNode,
        accesses: MutableList<Access>,
        diagnostics: DiagnosticSink,
    ): Pair<String, String>? {
        val entry = node.entries.values.singleOrNull() ?: return wrong(node.pos, diagnostics)
        val key = entry.key.value
        val value = entry.value
        val joiner = if (key == "all") "&&" else "||"
        return when {
            key == "not" -> {
                part(value, accesses, diagnostics)?.let { "!(${it.first})" to "!(${it.second})" }
            }

            key == "all" || key == "any" -> {
                val items = (value as? ListNode)?.items ?: listOf(value)
                val empty = if (key == "all") "true" else "false"
                joined(items, joiner, empty, accesses, diagnostics)
            }

            else -> {
                wrong(node.pos, diagnostics)
            }
        }
    }

    private fun wrong(
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): Nothing? {
        val message = "a condition group is a list of conditions or one of any, all and not"
        diagnostics.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, at, GROUP_HINT))
        return null
    }

    private companion object {
        const val GROUP_HINT = "write `conditions: [a, b]` or `any: [a, b]`, `all: [a, b]`, `not: a`"
    }
}
