package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos

/** `from..to`, both ends included: a value inside is picked at the time of use through `RandomSource` (R-VAL-03). */
public data class QRange<T : Comparable<T>>(
    public val from: T,
    public val to: T,
)

/** Reads `a..b` of [element]; a start after the end is [DiagnosticCode.RANGE_ORDER] (R-VAL-03). */
internal class RangeType<T : Comparable<T>>(
    name: String,
    private val element: ValueType<T>,
    private val example: String,
) : ValueType<QRange<T>> {
    override val name: String = name

    override val schema: ValueSchema = ValueSchema("string", "A range of ${element.name} values, such as $example.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): QRange<T>? {
        val text = scalarText(node)
        if (text == null || ".." !in text) {
            sink.report(wrongValue(node, "a range", example))
            return null
        }
        return readRange(text, node, sink)
    }

    override fun format(value: QRange<T>): String = "${element.format(value.from)}..${element.format(value.to)}"

    private fun readRange(
        text: String,
        node: RawNode,
        sink: DiagnosticSink,
    ): QRange<T>? {
        val from = element.parse(half(text, node.pos, before = true), sink)
        val to = from?.let { element.parse(half(text, node.pos, before = false), sink) }
        return if (from == null || to == null) null else ordered(from, to, node, sink)
    }

    private fun half(
        text: String,
        pos: SourcePos,
        before: Boolean,
    ): ScalarNode {
        val part = if (before) text.substringBefore("..") else text.substringAfter("..")
        return ScalarNode(part, ScalarType.STRING, pos)
    }

    private fun ordered(
        from: T,
        to: T,
        node: RawNode,
        sink: DiagnosticSink,
    ): QRange<T>? {
        if (from <= to) return QRange(from, to)
        val written = "${element.format(from)}..${element.format(to)}"
        val hint = "write the smaller value first, for example: $example"
        sink.report(Diagnostic(DiagnosticCode.RANGE_ORDER, "range $written starts after its end", node.pos, hint))
        return null
    }
}
