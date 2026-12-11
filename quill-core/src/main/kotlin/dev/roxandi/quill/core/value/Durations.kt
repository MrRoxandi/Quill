package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.MILLIS_PER_TICK
import java.math.BigDecimal

// The real time units in ticks; the tick itself is the base unit (docs/SPEC.md §4).
private const val TICKS_PER_SECOND = 1_000L / MILLIS_PER_TICK
private const val TICKS_PER_MINUTE = 60L * TICKS_PER_SECOND
private const val TICKS_PER_HOUR = 60L * TICKS_PER_MINUTE
private const val TICKS_PER_DAY = 24L * TICKS_PER_HOUR

private const val ZERO_AMOUNT = 0.0

// One `<number><unit>` part of a duration text; a long text is refused by the length of a number, not by the sum.
private val DURATION_PART = Regex("""(\d{1,19}(?:\.\d{1,19})?)([a-z]+)""")

// Whole ticks that also fit milliseconds; a longer duration has no meaning for a config.
private val MAX_TICKS: BigDecimal = BigDecimal.valueOf(Long.MAX_VALUE / MILLIS_PER_TICK)

/**
 * A duration in whole server ticks, never negative (docs/SPEC.md §4). Config text such as `30s` is read by
 * [ValueRegistry.duration], which knows the units; [millis] is the same duration in milliseconds.
 */
@JvmInline public value class QDuration(
    public val ticks: Long,
) : Comparable<QDuration> {
    init {
        require(ticks >= 0L) { "a duration cannot be negative: $ticks ticks" }
    }

    /** The same duration in milliseconds, [MILLIS_PER_TICK] of them per tick. */
    public val millis: Long
        get() = Math.multiplyExact(ticks, MILLIS_PER_TICK)

    override fun compareTo(other: QDuration): Int = ticks.compareTo(other.ticks)

    public companion object {
        /** The duration of zero ticks. */
        public val ZERO: QDuration = QDuration(0)

        /**
         * The duration of [millis], which must be a whole number of ticks.
         * @throws IllegalArgumentException when it is not.
         */
        public fun ofMillis(millis: Long): QDuration {
            require(millis % MILLIS_PER_TICK == 0L) { "$millis milliseconds is not a whole number of ticks" }
            return QDuration(millis / MILLIS_PER_TICK)
        }
    }
}

/** A unit of a duration: the [symbol] in a config and how many [ticks] it is (R-VAL-02). */
internal data class DurationUnit(
    val symbol: String,
    val ticks: Long,
)

/** The units a duration may use; `t` is always there, so every whole number of ticks has a text. */
internal class DurationUnits {
    private val registered = LinkedHashMap<String, DurationUnit>()

    init {
        register("t", 1L)
        register("s", TICKS_PER_SECOND)
        register("m", TICKS_PER_MINUTE)
        register("h", TICKS_PER_HOUR)
        register("d", TICKS_PER_DAY)
    }

    /** Adds a unit; a taken symbol or a unit that is not a positive number of ticks is an error (R-VAL-02). */
    fun register(
        symbol: String,
        ticks: Long,
    ) {
        require(UNIT_SYMBOL.matches(symbol)) { "a unit symbol is lowercase letters: \"$symbol\"" }
        require(ticks > 0L) { "the unit \"$symbol\" needs a positive number of ticks" }
        require(symbol !in registered) { "the unit \"$symbol\" is already registered" }
        registered[symbol] = DurationUnit(symbol, ticks)
    }

    operator fun get(symbol: String): DurationUnit? = registered[symbol]

    /** The units from the longest to the shortest: the order in which [formatDuration] prefers them. */
    fun bySize(): List<DurationUnit> = registered.values.sortedByDescending { it.ticks }
}

/** The shortest text of [value]: the longest registered unit that divides it exactly (R-VAL-01). */
internal fun formatDuration(
    value: QDuration,
    units: DurationUnits,
): String {
    val unit = units.bySize().firstOrNull { value.ticks != 0L && value.ticks % it.ticks == 0L }
    return if (unit == null) "${value.ticks}t" else "${value.ticks / unit.ticks}${unit.symbol}"
}

/** Reads a duration of the config units, such as `30s`, `20t` or `1h30m` (R-VAL-01, R-VAL-02). */
internal class DurationType(
    private val units: DurationUnits,
) : ScalarValueType<QDuration>(
        name = "duration",
        schema = ValueSchema("string", "A duration such as 30s, 20t or 1h30m."),
        expected = "a duration",
        example = "30s",
    ) {
    override fun read(text: String): QDuration? = readDuration(text, units)

    override fun write(value: QDuration): String = formatDuration(value, units)
}

/** [amount] per [per], such as `6/s` or `4/h` (docs/SPEC.md §4). */
public data class Rate(
    public val amount: Double,
    public val per: QDuration,
) {
    init {
        require(amount >= ZERO_AMOUNT && amount.isFinite()) { "a rate needs a finite amount that is not negative" }
        require(per.ticks > 0L) { "a rate needs a period of at least one tick" }
    }
}

/** Reads a speed: an amount and a period, `6/s`, `4/h` or `3/10m` (R-VAL-01). */
internal class RateType(
    private val units: DurationUnits,
) : ScalarValueType<Rate>(
        name = "rate",
        schema = ValueSchema("string", "An amount per a duration, such as 6/s or 4/h."),
        expected = "a speed",
        example = "6/s",
    ) {
    override fun read(text: String): Rate? {
        val amount = readNonNegative(text.substringBefore('/', ""))
        val periodText = text.substringAfter('/', "")
        val period = units[periodText]?.let { QDuration(it.ticks) } ?: readDuration(periodText, units)
        return if (amount == null || period == null || period.ticks == 0L) null else Rate(amount, period)
    }

    override fun write(value: Rate): String {
        val unit = units.bySize().firstOrNull { it.ticks == value.per.ticks }
        val period = unit?.symbol ?: formatDuration(value.per, units)
        return "${formatNumber(value.amount)}/$period"
    }
}

// One or more `<number><unit>` parts that cover the whole text, or null.
private fun readDuration(
    text: String,
    units: DurationUnits,
): QDuration? {
    // A bare zero is the only duration allowed without a unit.
    val ticks = if (text == "0") BigDecimal.ZERO else readTicks(text, units)
    val whole = ticks?.takeIf { it.stripTrailingZeros().scale() <= 0 && it <= MAX_TICKS }
    return whole?.let { QDuration(it.toLong()) }
}

// A part of a tick is refused rather than rounded.
private fun readTicks(
    text: String,
    units: DurationUnits,
): BigDecimal? {
    var end = 0
    val ticks = ArrayList<BigDecimal>()
    for (part in DURATION_PART.findAll(text)) {
        val unit = units[part.groupValues[2]]
        if (part.range.first != end || unit == null) return null
        ticks += BigDecimal(part.groupValues[1]) * BigDecimal(unit.ticks)
        end = part.range.last + 1
    }
    return if (end > 0 && end == text.length) ticks.fold(BigDecimal.ZERO, BigDecimal::add) else null
}

// The units of a duration in milliseconds, from the longest: the order in which they are written back.
private val MILLIS_UNITS =
    linkedMapOf(
        "d" to 86_400_000L,
        "h" to 3_600_000L,
        "m" to 60_000L,
        "s" to 1_000L,
        "t" to MILLIS_PER_TICK,
        "ms" to 1L,
    )

private val MAX_MILLIS: BigDecimal = BigDecimal.valueOf(Long.MAX_VALUE)

/**
 * Reads a real-time duration in whole milliseconds, such as `120ms`, `1.5s` or `1s200ms`: for a time shorter than a
 * tick, which [DurationType] does not round to. The units are fixed: `ms`, `t`, `s`, `m`, `h`, `d`.
 */
internal class MillisType :
    ScalarValueType<java.time.Duration>(
        name = "millis",
        schema = ValueSchema("string", "A duration in milliseconds such as 120ms, 1.5s or 1s200ms."),
        expected = "a duration in milliseconds",
        example = "120ms",
    ) {
    override fun read(text: String): java.time.Duration? {
        // A bare zero is the only one allowed without a unit; a part of a millisecond is refused rather than rounded.
        val millis = if (text == "0") BigDecimal.ZERO else readMillis(text)
        val whole = millis?.takeIf { it.stripTrailingZeros().scale() <= 0 && it <= MAX_MILLIS }
        return whole?.let { java.time.Duration.ofMillis(it.toLong()) }
    }

    override fun write(value: java.time.Duration): String {
        val millis = value.toMillis()
        // Ticks are read but not written: 1500ms is clearer than 30t.
        val unit = MILLIS_UNITS.entries.firstOrNull { it.key != "t" && millis != 0L && millis % it.value == 0L }
        return if (unit == null) "${millis}ms" else "${millis / unit.value}${unit.key}"
    }
}

// One or more `<number><unit>` parts of MILLIS_UNITS that cover the whole text, or null.
private fun readMillis(text: String): BigDecimal? {
    var end = 0
    var millis = BigDecimal.ZERO
    for (part in DURATION_PART.findAll(text)) {
        val unit = MILLIS_UNITS[part.groupValues[2]]
        if (part.range.first != end || unit == null) return null
        millis += BigDecimal(part.groupValues[1]) * BigDecimal(unit)
        end = part.range.last + 1
    }
    return millis.takeIf { end > 0 && end == text.length }
}
