package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos

// A name that an expression can write without quotes, such as `curve(lay_by_hunger, need)`.
private val CURVE_NAME = Regex("[a-z_][a-z0-9_]*")

// The key every top-level file may carry (R-CFG-12); it is not a curve.
private const val CONFIG_VERSION = "config-version"

private const val CURVE_HINT = "for example: [[0, 1], [0.5, 0.8], [1, 0]], with x growing from point to point"

/**
 * A piecewise linear function written as a list of points `[x, y]` (docs/SPEC.md §4, R-EXP-09): at least two points,
 * each exactly two numbers, x strictly growing. [parse] is the only way to make one, so a curve is always valid.
 *
 * @property points the points in the order of the config, x strictly growing
 */
public class Curve private constructor(
    public val points: List<Pair<Double, Double>>,
) {
    /** Linear between two points; before the first and after the last one, the value of that point. */
    public fun at(x: Double): Double {
        require(!x.isNaN()) { "the argument of a curve is not a number" }
        val found = points.binarySearchBy(x) { it.first }
        val next = -found - 1
        return when {
            found >= 0 -> points[found].second
            next == 0 -> points.first().second
            next == points.size -> points.last().second
            else -> between(points[next - 1], points[next], x)
        }
    }

    /** The curve as a YAML flow list, such as `[[0, 1], [1, 0]]`; parsing it gives an equal curve (R-VAL-01). */
    public fun format(): String =
        points.joinToString(", ", "[", "]") { (x, y) -> "[${formatNumber(x)}, ${formatNumber(y)}]" }

    override fun equals(other: Any?): Boolean = other is Curve && other.points == points

    override fun hashCode(): Int = points.hashCode()

    override fun toString(): String = format()

    public companion object {
        /** Reads a curve from [node]; a wrong one is `QL-CFG-021` at the offending node and gives null (R-VAL-06). */
        @Suppress("ReturnCount")
        public fun parse(
            node: RawNode,
            sink: DiagnosticSink,
        ): Curve? {
            val items = (node as? ListNode)?.items.orEmpty()
            if (items.size < 2) return wrong(sink, "a curve is a list of at least two points [x, y]", node.pos)
            val points = ArrayList<Pair<Double, Double>>(items.size)
            for (item in items) {
                val point = point(item) ?: return wrong(sink, "a point is [x, y] with two numbers", item.pos)
                val previous = points.lastOrNull()
                if (previous != null && point.first <= previous.first) {
                    val message = "x must grow from point to point: ${point.first} comes after ${previous.first}"
                    return wrong(sink, message, item.pos)
                }
                points += point
            }
            return Curve(points)
        }

        /**
         * Reads a map of named curves, such as a `curves.yml` of the consumer: name → points. A name is
         * `[a-z_][a-z0-9_]*`; `config-version` is skipped. A wrong name or curve is `QL-CFG-021` and is left out, the
         * other curves are kept. A [node] that is not a map is `QL-CFG-021` and gives no curves.
         */
        public fun parseNamed(
            node: RawNode,
            sink: DiagnosticSink,
        ): Map<String, Curve> {
            if (node !is MapNode) {
                sink.report(wrongValue(node, "a map of curve names to points", "lay_by_hunger: [[0, 1], [1, 0]]"))
                return emptyMap()
            }
            val curves = LinkedHashMap<String, Curve>()
            node.entries.filterKeys { it != CONFIG_VERSION }.forEach { (name, entry) ->
                if (CURVE_NAME.matches(name)) {
                    parse(entry.value, sink)?.let { curves[name] = it }
                } else {
                    val message = "a curve name is a-z, 0-9 and _, not starting with a digit, got \"${shorten(name)}\""
                    val hint = "for example: lay_by_hunger"
                    sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, entry.key.pos, hint))
                }
            }
            return curves
        }

        private fun point(node: RawNode): Pair<Double, Double>? {
            val items = (node as? ListNode)?.items ?: return null
            val numbers = items.map { item -> (item as? ScalarNode)?.let { readNumber(it.value) } }
            val x = numbers.getOrNull(0)
            val y = numbers.getOrNull(1)
            return if (numbers.size == 2 && x != null && y != null) x to y else null
        }

        private fun wrong(
            sink: DiagnosticSink,
            message: String,
            at: SourcePos,
        ): Curve? {
            sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, at, CURVE_HINT))
            return null
        }

        private fun between(
            from: Pair<Double, Double>,
            to: Pair<Double, Double>,
            x: Double,
        ): Double {
            val share = (x - from.first) / (to.first - from.first)
            // Not from + (to - from) * share: the difference of two huge values is infinite.
            return from.second * (1 - share) + to.second * share
        }
    }
}

/** A curve as a value type of [ValueRegistry], such as `[[0, 1], [1, 0]]` (R-EXP-09). */
public object CurveValueType : ValueType<Curve> {
    override val name: String = "curve"

    override val schema: ValueSchema =
        ValueSchema("array", "A list of at least two points [x, y] of numbers, x strictly growing.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): Curve? = Curve.parse(node, sink)

    override fun format(value: Curve): String = value.format()
}
