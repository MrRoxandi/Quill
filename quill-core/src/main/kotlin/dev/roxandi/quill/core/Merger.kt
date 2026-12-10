package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry
import java.math.BigDecimal

// The key suffixes of R-CFG-07; a null value (`~`) deletes a key and is not a suffix.
private const val OPERATORS = "+-!"

// A value that changes the inherited value instead of replacing it, such as "*1.5", "+5" or "-5".
private val CHANGE = Regex("""([*+-])(\d{1,19}(?:\.\d{1,19})?)""")

/**
 * Merges one tree over another by R-CFG-07: maps go deep, lists and scalars are replaced, and the key suffixes
 * `+` (append), `-` (remove) and `!` (replace a map) change that. A null value deletes what it inherits, and a quoted
 * value such as `"+5"` or `"-5"` changes the inherited number instead of replacing it. `"*1.5"` multiplies any
 * quantity of [values]: a number, a speed, a ratio, a duration, a range or a percentage. Every value keeps the
 * position of the layer that set it last. A list under a key of [accumulate] is appended to the inherited one, as if
 * it were written with `+` (R-CFG-14).
 */
public class Merger
    @JvmOverloads
    constructor(
        private val sink: DiagnosticSink,
        /** The value types that read a multiplied quantity, with the units of the consumer (R-VAL-02). */
        values: ValueRegistry = ValueRegistry(),
        /** The keys whose lists accumulate across layers instead of replacing each other (R-CFG-14). */
        private val accumulate: Set<String> = emptySet(),
    ) {
        private val multiplier = Multiplier(values)

        /** [over] applied to [base]; neither tree is changed. */
        public fun merge(
            base: MapNode,
            over: MapNode,
        ): MapNode {
            val entries = LinkedHashMap(base.entries)
            over.entries.values.forEach { apply(entries, it) }
            return MapNode(entries, over.pos)
        }

        private fun apply(
            entries: LinkedHashMap<String, MapEntry>,
            entry: MapEntry,
        ) {
            val written = entry.key.value
            val operator = written.lastOrNull()?.takeIf { written.length > 1 && it in OPERATORS }
            val key = if (operator == null) written else written.dropLast(1)
            val value = entry.value
            val old = entries[key]?.value?.takeUnless(::isNull)
            val accumulates = accumulates(operator, key, value, old)
            if (operator != null && old == null) {
                val message = """the parent has no "$key", so "$written" is applied as it is"""
                sink.report(Diagnostic(DiagnosticCode.SUFFIX_WITHOUT_PARENT, message, entry.key.pos))
            }
            val result =
                when {
                    operator == '+' || operator == '-' || accumulates -> {
                        changeList(old, value, operator ?: '+')
                    }

                    isNull(value) -> {
                        entries.remove(key)
                        null
                    }

                    value is MapNode -> {
                        merge((old as? MapNode).takeUnless { operator == '!' } ?: empty(value), value)
                    }

                    else -> {
                        changed(old, value)
                    }
                }
            if (result != null) entries[key] = MapEntry(ScalarNode(key, ScalarType.STRING, entry.key.pos), result)
        }

        // R-CFG-14: a list over a list, or over nothing, under a key that accumulates and has no suffix.
        private fun accumulates(
            operator: Char?,
            key: String,
            value: RawNode,
            old: RawNode?,
        ) = operator == null && key in accumulate && value is ListNode && (old == null || old is ListNode)

        private fun empty(value: MapNode) = MapNode(emptyMap(), value.pos)

        /** The inherited list with [value] added, or without its elements; null leaves the key as it is. */
        private fun changeList(
            old: RawNode?,
            value: RawNode,
            operator: Char,
        ): RawNode? =
            when {
                value !is ListNode || (old != null && old !is ListNode) -> {
                    wrong(value, "\"$operator\" works on a list with a list")
                }

                operator == '+' -> {
                    ListNode(old?.items.orEmpty() + value.items, value.pos)
                }

                old == null -> {
                    null
                }

                else -> {
                    // A set: both lists come from users and may be long.
                    val removed = value.items.mapTo(HashSet(), ::content)
                    ListNode(old.items.filterNot { content(it) in removed }, value.pos)
                }
            }

        /** [value] itself, or the inherited value changed by `"*1.5"`, `"+5"` or `"-5"`. */
        private fun changed(
            old: RawNode?,
            value: RawNode,
        ): RawNode? {
            val change = changeOf(value) ?: return value
            return scaled(old, value, change)
        }

        private fun scaled(
            old: RawNode?,
            value: RawNode,
            change: Change,
        ): RawNode? {
            val inherited =
                (old as? ScalarNode)
                    ?.takeIf { it.type == ScalarType.INT || it.type == ScalarType.FLOAT }
                    ?.value
                    ?.toBigDecimalOrNull()
            if (inherited == null) {
                val text = (value as ScalarNode).value
                val quantity = (old as? ScalarNode)?.takeIf { it.type == ScalarType.STRING && change.sign == '*' }
                return if (quantity == null) {
                    wrong(value, "cannot apply $text: it needs a number above it")
                } else {
                    multiplied(quantity.value, value, change.number)
                }
            }
            val result = inherited.change(change).stripTrailingZeros()
            val type = if (result.scale() <= 0) ScalarType.INT else ScalarType.FLOAT
            return ScalarNode(result.toPlainString(), type, value.pos)
        }

        /** The inherited [text] of a quantity times [factor]; a refused product is `QL-CFG-021` and null. */
        private fun multiplied(
            text: String,
            value: ScalarNode,
            factor: BigDecimal,
        ): RawNode? =
            try {
                ScalarNode(multiplier.multiply(text, factor), ScalarType.STRING, value.pos)
            } catch (refusal: Refusal) {
                wrong(value, "cannot apply ${value.value}: ${refusal.message}", refusal.hint)
            }

        private fun wrong(
            value: RawNode,
            message: String,
            hint: String? = null,
        ): Nothing? {
            sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, value.pos, hint))
            return null
        }
    }

private data class Change(
    val sign: Char,
    val number: BigDecimal,
)

private fun BigDecimal.change(change: Change): BigDecimal =
    when (change.sign) {
        '*' -> multiply(change.number)
        '+' -> add(change.number)
        else -> subtract(change.number)
    }

private fun changeOf(node: RawNode): Change? =
    (node as? ScalarNode)
        ?.takeIf { it.type == ScalarType.STRING }
        ?.value
        ?.let(CHANGE::matchEntire)
        ?.let { Change(it.groupValues[1].single(), it.groupValues[2].toBigDecimal()) }

private fun isNull(node: RawNode) = node is ScalarNode && node.type == ScalarType.NULL

/** The value without positions, so that a removal compares values and not where they were written. */
private fun content(node: RawNode): Any? =
    when (node) {
        is ScalarNode -> node.value.takeUnless { node.type == ScalarType.NULL }
        is ListNode -> node.items.map(::content)
        is MapNode -> node.entries.mapValues { content(it.value.value) }
    }
