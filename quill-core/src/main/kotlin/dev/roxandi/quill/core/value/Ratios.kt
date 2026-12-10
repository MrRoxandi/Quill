package dev.roxandi.quill.core.value

private const val ZERO_VALUE = 0.0

/** The units a consumer writes after a ratio, such as `b` for blocks (docs/SPEC.md §4). */
internal class RatioUnits {
    private val symbols = LinkedHashSet<String>()

    /** Adds a unit; a taken symbol or one that is not lowercase letters is an error, not a diagnostic. */
    fun register(symbol: String) {
        require(UNIT_SYMBOL.matches(symbol)) { "a unit symbol is lowercase letters: \"$symbol\"" }
        require(symbols.add(symbol)) { "the unit \"$symbol\" is already registered" }
    }

    operator fun contains(symbol: String): Boolean = symbol in symbols
}

/**
 * [count] per [per] of [unit], such as `6/4b`: six per four blocks (docs/SPEC.md §4). The unit is registered by the
 * consumer through [ValueRegistry.registerRatioUnit].
 */
public data class Ratio(
    public val count: Double,
    public val per: Double,
    public val unit: String,
) {
    init {
        require(count >= ZERO_VALUE && count.isFinite()) { "a ratio needs a finite count that is not negative" }
        require(per > ZERO_VALUE && per.isFinite()) { "a ratio needs a positive amount of its unit" }
    }
}

/** Reads a ratio of a registered unit, such as `6/4b` (R-VAL-01). */
internal class RatioType(
    private val units: RatioUnits,
) : ScalarValueType<Ratio>(
        name = "ratio",
        schema = ValueSchema("string", "A count per an amount of a unit, such as 6/4b."),
        expected = "a count per a unit",
        example = "6/4b",
    ) {
    override fun read(text: String): Ratio? {
        val count = readNonNegative(text.substringBefore('/', ""))
        val rest = text.substringAfter('/', "")
        val unit = rest.takeLastWhile { it in 'a'..'z' }
        val per = readNonNegative(rest.dropLast(unit.length))?.takeIf { it > ZERO_VALUE }
        return if (count != null && per != null && unit in units) Ratio(count, per, unit) else null
    }

    override fun write(value: Ratio): String = "${formatNumber(value.count)}/${formatNumber(value.per)}${value.unit}"
}
