package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import java.time.DayOfWeek
import java.time.LocalTime

// A unit symbol is lowercase letters, so a duration text never needs quoting.
internal val UNIT_SYMBOL = Regex("[a-z]+")

private const val SHOWN_TEXT = 60

/** How a type describes the text of a value to the JSON Schema export (R-SCM-04). */
public data class ValueSchema(
    /** The JSON Schema type of the value: `string`, `integer`, `number`, `boolean` or `array`. */
    public val type: String,
    /** What a value of the type means, in English. */
    public val description: String,
    /** A regular expression of the written form, or null when it is not a single pattern. */
    public val pattern: String? = null,
)

/** One kind of config value (docs/SPEC.md §4): it reads a node and writes the text back. */
public interface ValueType<T> {
    /** The name of the type in a schema and in messages, such as `duration`. */
    public val name: String

    /** How this type is described in the exported JSON Schema (R-SCM-04). */
    public val schema: ValueSchema

    /** Reads [node]; a wrong value is reported as [DiagnosticCode.VALUE_TYPE] at the node and gives null (R-VAL-06). */
    public fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): T?

    /** The text of [value] that [parse] turns back into an equal value (R-VAL-01). */
    public fun format(value: T): String
}

/**
 * The value types of the library and of the consumer (docs/SPEC.md §4). The built-in types are ready to use; a
 * consumer adds its own types and units before it compiles content. Registration is a setup step, not thread safe.
 */
public class ValueRegistry {
    private val durationUnits = DurationUnits()
    private val ratioUnits = RatioUnits()
    private val types = LinkedHashMap<String, ValueType<*>>()

    /** Whole numbers such as `3`. */
    public val integer: ValueType<Int> = IntegerType()

    /** Decimal numbers such as `0.5`. */
    public val decimal: ValueType<Double> = DecimalType()

    /** Text such as `"x"`. */
    public val text: ValueType<String> = TextType()

    /** Booleans such as `true`. */
    public val boolean: ValueType<Boolean> = BooleanType()

    /** Durations in ticks, such as `30s`, `20t`, `1h30m` or a unit of the consumer (R-VAL-02). */
    public val duration: ValueType<QDuration> = DurationType(durationUnits)

    /**
     * Real-time durations in whole milliseconds, such as `120ms` or `1.5s`, for times shorter than a tick (R-VAL-07);
     * [duration] stays in ticks.
     */
    public val millis: ValueType<java.time.Duration> = MillisType()

    /** Speeds such as `6/s` (R-VAL-01). */
    public val rate: ValueType<Rate> = RateType(durationUnits)

    /** Counts per a unit of the consumer, such as `6/4b`. */
    public val ratio: ValueType<Ratio> = RatioType(ratioUnits)

    /** Ranges of decimal numbers such as `3..6`, both ends included (R-VAL-03). */
    public val numberRange: ValueType<QRange<Double>> = RangeType("number-range", decimal, "3..6")

    /** Ranges of durations such as `0.8s..2.5s`, both ends included (R-VAL-03). */
    public val durationRange: ValueType<QRange<QDuration>> = RangeType("duration-range", duration, "0.8s..2.5s")

    /** Distributions: `normal(1.0, 0.1)`, `uniform(2, 5)` or `weighted{a: 3, b: 1}`. */
    public val distribution: ValueType<Distribution> = DistributionType()

    /** Chances as a share or a percentage, such as `0.05` or `5%`. */
    public val chance: ValueType<Chance> = ChanceType()

    /** Ids such as `minecraft:barrel` or a bare `plain`. */
    public val id: ValueType<QId> = IdType()

    /** Tags such as `#manna:open`. */
    public val tag: ValueType<QTag> = TagType()

    /** Colors such as `#ff9f1a`, `#80ff9f1a` or `gold`. */
    public val color: ValueType<QColor> = ColorType()

    /** Times of day such as `18:00`. */
    public val time: ValueType<LocalTime> = TimeType()

    /** Days of the week such as `SAT`. */
    public val dayOfWeek: ValueType<DayOfWeek> = DayOfWeekType()

    /** Cron expressions such as `0 18 * * FRI` (R-VAL-04). */
    public val cron: ValueType<CronExpr> = CronValueType

    /** Windows of the day such as `22:00-02:00` (R-VAL-05). */
    public val timeWindow: ValueType<TimeWindow> = TimeWindowValueType

    /** Curves such as `[[0, 1], [0.5, 0.8], [1, 0]]` (R-EXP-09). */
    public val curve: ValueType<Curve> = CurveValueType

    init {
        listOf(
            integer,
            decimal,
            text,
            boolean,
            duration,
            millis,
            rate,
            ratio,
            numberRange,
            durationRange,
            distribution,
            chance,
            id,
            tag,
            color,
            time,
            dayOfWeek,
            cron,
            timeWindow,
            curve,
        ).forEach { register(it) }
    }

    /**
     * Adds [type] under its [ValueType.name].
     * @throws IllegalArgumentException when a type of that name is already registered.
     */
    public fun <T> register(type: ValueType<T>) {
        require(type.name !in types) { "the value type \"${type.name}\" is already registered" }
        types[type.name] = type
    }

    /** The type named [name], or null when the registry has no such type. */
    public operator fun get(name: String): ValueType<*>? = types[name]

    /** Every registered type by its name, in the order of registration. */
    public val all: Map<String, ValueType<*>>
        get() = types.toMap()

    /**
     * Adds a duration unit, such as `registerDurationUnit("gd", ticks = 24_000)` for a game day (R-VAL-02).
     * @throws IllegalArgumentException when the symbol is taken or the unit is not a positive number of ticks.
     */
    public fun registerDurationUnit(
        symbol: String,
        ticks: Long,
    ) {
        durationUnits.register(symbol, ticks)
    }

    /**
     * Adds a unit for [Ratio], such as `b` for blocks (docs/SPEC.md §4).
     * @throws IllegalArgumentException when the symbol is taken or is not lowercase letters.
     */
    public fun registerRatioUnit(symbol: String) {
        ratioUnits.register(symbol)
    }
}

/** How [node] looks in a message: its text, or a word for a collection. */
internal fun describe(node: RawNode): String =
    when (node) {
        is ScalarNode -> "\"${shorten(node.value)}\""
        is ListNode -> "a list"
        is MapNode -> "a map"
    }

/** [text] cut to a length that keeps a message readable. */
internal fun shorten(text: String): String = if (text.length > SHOWN_TEXT) text.take(SHOWN_TEXT) + "…" else text

/** The text of [node] when it is a single value; null for a collection and for `~`. */
internal fun scalarText(node: RawNode): String? = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value

/** The diagnostic of a value that a type cannot read, with an example of a correct record (R-VAL-06). */
internal fun wrongValue(
    node: RawNode,
    expected: String,
    example: String,
): Diagnostic =
    Diagnostic(
        DiagnosticCode.VALUE_TYPE,
        "expected $expected, got ${describe(node)}",
        node.pos,
        "for example: $example",
    )

/** The base of every type that reads one scalar: a subclass reads the text and writes it back (R-VAL-06). */
internal abstract class ScalarValueType<T>(
    name: String,
    schema: ValueSchema,
    private val expected: String,
    private val example: String,
) : ValueType<T> {
    final override val name: String = name

    final override val schema: ValueSchema = schema

    final override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): T? {
        val value = scalarText(node)?.let(::read)
        if (value == null) sink.report(wrongValue(node, expected, example))
        return value
    }

    final override fun format(value: T): String = write(value)

    /** Reads [text]; null means a wrong value. */
    protected abstract fun read(text: String): T?

    /** Writes [value] so that [read] turns it back into an equal value. */
    protected abstract fun write(value: T): String
}
