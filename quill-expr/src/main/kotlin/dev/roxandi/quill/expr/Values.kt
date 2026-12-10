package dev.roxandi.quill.expr

import dev.roxandi.quill.core.MILLIS_PER_TICK

private const val SHOWN_LENGTH = 60
private const val MILLIS_PER_SECOND = 1_000L
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 3_600_000L
private const val MILLIS_PER_DAY = 86_400_000L

// One number with its unit; a duration such as `1h30m` is a sum of these parts.
private val DURATION_PART = Regex("""(\d{1,19})(t|s|m|h|d)""")

/*
 * Helpers of value parsing and of error messages.
 *
 * shortcut: unify with quill-core value helpers when ValueRegistry lands.
 */

/** A long text from a config is shown cut; the whole one stays in the diagnostic only when asked for. */
internal fun shorten(text: String): String = if (text.length > SHOWN_LENGTH) text.take(SHOWN_LENGTH) + "…" else text

/** The `t`, `s`, `m`, `h` and `d` units of a duration in an expression (R-EXP-01). */
internal fun readDuration(
    text: String,
    unit: DurationUnit,
): Long? {
    var at = 0
    var millis = 0L
    var valid = true
    while (valid && at < text.length) {
        val part = DURATION_PART.matchAt(text, at)
        if (part == null) {
            valid = false
        } else {
            val amount = part.destructured.component1().toLongOrNull()
            val factor = millisOf(part.destructured.component2())
            if (amount == null || factor == null) {
                valid = false
            } else {
                try {
                    millis = Math.addExact(millis, Math.multiplyExact(amount, factor))
                    at += part.value.length
                } catch (_: ArithmeticException) {
                    valid = false
                }
            }
        }
    }
    return if (valid) millisIn(millis, unit) else null
}

private fun millisOf(symbol: String): Long? =
    when (symbol) {
        "t" -> MILLIS_PER_TICK
        "s" -> MILLIS_PER_SECOND
        "m" -> MILLIS_PER_MINUTE
        "h" -> MILLIS_PER_HOUR
        "d" -> MILLIS_PER_DAY
        else -> null
    }

private fun millisIn(
    millis: Long,
    unit: DurationUnit,
): Long = if (unit == DurationUnit.MILLIS) millis else millis / MILLIS_PER_TICK
