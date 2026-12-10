package dev.roxandi.quill.core.value

private const val PERCENT = 100.0
private const val LOWEST_SHARE = 0.0
private const val HIGHEST_SHARE = 1.0
private const val LOWEST_WEIGHT = 0.0

private val NORMAL = Regex("""normal\(([^,()]*),([^,()]*)\)""")
private val UNIFORM = Regex("""uniform\(([^,()]*),([^,()]*)\)""")
private val WEIGHTED = Regex("""weighted\{([^{}]*)}""")
private val CHOICE = Regex("[A-Za-z0-9_.-]+")

/** A random distribution named in a config (docs/SPEC.md §4). */
public sealed interface Distribution {
    /** `normal(mean, deviation)`: a value around [mean] with [deviation]. */
    public data class Normal(
        public val mean: Double,
        public val deviation: Double,
    ) : Distribution

    /** `uniform(from, to)`: an even value between [from] and [to]. */
    public data class Uniform(
        public val from: Double,
        public val to: Double,
    ) : Distribution

    /** `weighted{a: 3, b: 1}`: choices with their relative weights, at least one of them positive. */
    public data class Weighted(
        public val weights: Map<String, Double>,
    ) : Distribution
}

/** A share between zero and one, such as `0.05` or `5%` (docs/SPEC.md §4). */
@JvmInline public value class Chance(
    public val share: Double,
) {
    init {
        require(share in LOWEST_SHARE..HIGHEST_SHARE) { "a chance is between 0 and 1: $share" }
    }
}

/** Reads `normal(1.0, 0.1)`, `uniform(2, 5)` or `weighted{a: 3, b: 1}`. */
internal class DistributionType :
    ScalarValueType<Distribution>(
        name = "distribution",
        schema =
            ValueSchema(
                "string",
                "A distribution such as normal(1.0, 0.1), uniform(2, 5) or weighted{a: 3, b: 1}.",
            ),
        expected = "a distribution",
        example = "normal(1.0, 0.1)",
    ) {
    override fun read(text: String): Distribution? = readNormal(text) ?: readUniform(text) ?: readWeighted(text)

    override fun write(value: Distribution): String =
        when (value) {
            is Distribution.Normal -> {
                "normal(${formatNumber(value.mean)}, ${formatNumber(value.deviation)})"
            }

            is Distribution.Uniform -> {
                "uniform(${formatNumber(value.from)}, ${formatNumber(value.to)})"
            }

            is Distribution.Weighted -> {
                "weighted{" +
                    value.weights.entries.joinToString(", ") { "${it.key}: ${formatNumber(it.value)}" } +
                    "}"
            }
        }
}

/** Reads a chance as a share `0..1` or a percentage such as `5%` (R-VAL-01). */
internal class ChanceType :
    ScalarValueType<Chance>(
        name = "chance",
        schema = ValueSchema("string", "A chance as a share or a percentage, such as 0.05 or 5%."),
        expected = "a chance",
        example = "5%",
    ) {
    override fun read(text: String): Chance? {
        val share = if (text.endsWith('%')) readNumber(text.dropLast(1))?.div(PERCENT) else readNumber(text)
        return share?.takeIf { it in LOWEST_SHARE..HIGHEST_SHARE }?.let(::Chance)
    }

    override fun write(value: Chance): String = formatNumber(value.share)
}

private fun readNormal(text: String): Distribution? {
    val match = NORMAL.matchEntire(text) ?: return null
    val mean = readNumber(match.groupValues[1].trim())
    val deviation = readNumber(match.groupValues[2].trim())?.takeIf { it >= LOWEST_WEIGHT }
    return if (mean == null || deviation == null) null else Distribution.Normal(mean, deviation)
}

private fun readUniform(text: String): Distribution? {
    val match = UNIFORM.matchEntire(text) ?: return null
    val from = readNumber(match.groupValues[1].trim())
    val to = readNumber(match.groupValues[2].trim())
    return if (from == null || to == null || from > to) null else Distribution.Uniform(from, to)
}

private fun readWeighted(text: String): Distribution? {
    val body = WEIGHTED.matchEntire(text)?.groupValues?.get(1) ?: return null
    val weights = LinkedHashMap<String, Double>()
    var valid = body.isNotEmpty()
    for (part in body.split(',')) {
        val choice = part.substringBefore(':', "").trim()
        val weight = readNumber(part.substringAfter(':', "").trim())?.takeIf { it >= LOWEST_WEIGHT }
        if (!CHOICE.matches(choice) || weight == null || weights.put(choice, weight) != null) valid = false
    }
    return if (valid && weights.values.any { it > LOWEST_WEIGHT }) Distribution.Weighted(weights) else null
}
