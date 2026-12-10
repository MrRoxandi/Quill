package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.core.value.QRange
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueType
import java.math.BigDecimal

private val HUNDRED = BigDecimal(100)

// Whole ticks that also fit milliseconds, as QDuration.millis needs.
private val MAX_TICKS = BigDecimal(Long.MAX_VALUE / MILLIS_PER_TICK)

private const val KINDS = "a number, a speed, a ratio, a duration, a range of them or a percentage"

/** Why a quantity cannot be multiplied; the merger reports it as `QL-CFG-021`. */
internal class Refusal(
    override val message: String,
    val hint: String,
) : Exception(message)

/**
 * The text of an inherited quantity times a factor, by R-CFG-07: a number, the amount of a speed or a ratio, a
 * duration, both ends of a range or a percentage. The value is read with the consumer's units of [values] and written
 * back in the form of its type. Nothing is rounded: a part of a tick or a chance over 100% is refused.
 */
internal class Multiplier(
    private val values: ValueRegistry,
) {
    /**
     * [text] times [factor].
     * @throws Refusal when [text] is not a quantity or the product is not a valid value of its type.
     */
    fun multiply(
        text: String,
        factor: BigDecimal,
    ): String {
        val node = ScalarNode(text, ScalarType.STRING, SourcePos("", 1, 1))

        // A failed read only means "not this type": the inherited value was checked where it was written.
        fun <T> read(type: ValueType<T>): T? = type.parse(node, DiagnosticSink())

        fun <T> scaled(
            type: ValueType<T>,
            change: (T) -> T,
        ): String? = read(type)?.let { type.format(change(it)) }

        val by = factor.toPlainString()
        val number = { value: Double -> times(value, factor, text, by) }
        val duration = { value: QDuration -> times(value, factor, text, by) }
        return scaled(values.decimal, number)
            ?: scaled(values.rate) { it.copy(amount = number(it.amount)) }
            ?: scaled(values.ratio) { it.copy(count = number(it.count)) }
            ?: scaled(values.numberRange) { QRange(number(it.from), number(it.to)) }
            ?: scaled(values.durationRange) { QRange(duration(it.from), duration(it.to)) }
            ?: percent(text, factor, by, read(values.chance) != null)
            ?: scaled(values.duration, duration)
            ?: throw Refusal("\"$text\" above it cannot be multiplied", "\"*N\" multiplies $KINDS")
    }

    // A percentage stays one; a share such as 0.05 is a plain number and never gets here.
    private fun percent(
        text: String,
        factor: BigDecimal,
        by: String,
        isChance: Boolean,
    ): String? {
        if (!isChance || !text.endsWith('%')) return null
        val product = BigDecimal(text.dropLast(1)) * factor
        if (product > HUNDRED) {
            throw Refusal("\"$text\" times $by is a chance above 100%", "write the chance itself instead of \"*$by\"")
        }
        return product.stripTrailingZeros().toPlainString() + "%"
    }
}

// Decimal arithmetic, so that 0.1 * 3 is 0.3 and not 0.30000000000000004.
private fun times(
    value: Double,
    factor: BigDecimal,
    text: String,
    by: String,
): Double =
    (BigDecimal.valueOf(value) * factor).toDouble().takeIf(Double::isFinite)
        ?: throw Refusal("\"$text\" times $by is too large", "write the value itself instead of \"*$by\"")

private fun times(
    value: QDuration,
    factor: BigDecimal,
    text: String,
    by: String,
): QDuration {
    val ticks = BigDecimal(value.ticks) * factor
    if (ticks.stripTrailingZeros().scale() > 0) {
        throw Refusal(
            "\"$text\" times $by is not a whole number of ticks",
            "a duration is not rounded: pick a factor that gives whole ticks, or write the duration itself",
        )
    }
    if (ticks > MAX_TICKS) throw Refusal("\"$text\" times $by is too long", "write the duration itself")
    return QDuration(ticks.toLong())
}
