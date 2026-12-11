// The vocabulary of R-SCM has one function per value type of SPEC §4, so this file is long by design.
@file:Suppress("TooManyFunctions")

package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueType

/** What a key of a schema may hold (docs/SPEC.md §5). Built with the functions of [SchemaScope]. */
public sealed interface SchemaType

/** A single value read by [type]; [range] bounds a whole number, as in `int(1..6)`. */
public data class ValueOf(
    public val type: ValueType<*>,
    public val range: IntRange? = null,
) : SchemaType

/** One of [options], compared as written. */
public data class ChoiceOf(
    public val options: Set<String>,
) : SchemaType

/** A list whose items are [item]. */
public data class ListOf(
    public val item: SchemaType,
) : SchemaType

/** A map of the author's keys whose values are [value], such as `params`. */
public data class MapOf(
    public val value: SchemaType,
) : SchemaType

/**
 * A map of the keys in [fields]. Of every set in [exactlyOne] the map holds exactly one key (R-SCM-07), such as one of
 * `item`, `table` or `loot`.
 */
public data class SectionOf(
    public val fields: Map<String, SchemaField>,
    public val exactlyOne: List<Set<String>> = emptyList(),
) : SchemaType

/**
 * The section that [SchemaRegistry.define] registered under [name] (R-SCM-06): one section used by several keys, or by
 * itself, such as a provider that holds another provider.
 */
public data class RefOf(
    public val name: String,
) : SchemaType

/**
 * The default of a section key that fills an absent section with the defaults of its own keys (R-SCM-08), so that a
 * file without `flare:` still gets `flare: { provider: caller }`.
 */
public data object SectionDefaults

/**
 * An `on:` block of R-ACT-05: an event and the list of its actions. [events] are the event names the consumer
 * declared, which the exported JSON Schema suggests to an editor; the names themselves are checked by R-ACT-05.
 */
public data class HandlersOf(
    public val events: Set<String>,
) : SchemaType

/** A value that the schema does not check. */
public data object Anything : SchemaType

/** A value that any of [options] accepts. */
public data class AnyOf(
    public val options: List<SchemaType>,
) : SchemaType

/**
 * A key of a [SectionOf]: its [type], whether it is [required] (R-SCM-02), its [default] and the [feature] it needs
 * (R-SCM-05).
 */
public data class SchemaField(
    public val type: SchemaType,
    public val required: Boolean = false,
    public val default: Any? = null,
    public val feature: String? = null,
)

/**
 * The keys of one section of a schema, written with the Kotlin DSL of R-SCM-01 … R-SCM-05. The vocabulary has one
 * function per value type of SPEC §4, so this class is long by design.
 *
 * ```kotlin
 * registry.schema("drops") {
 *     key("name", text(), required = true)
 *     key("rows", int(1..6), default = 3)
 *     key("phases") { key("landed") { key("lock", duration()) } }
 *     key("on", handlers(events = setOf("start", "tick")))
 *     key("flag", text(), requiresFeature = "worldguard")
 *     open("params")
 * }
 * ```
 *
 * A repeated key is a registration error (R-SCM-03). Building a schema is a setup step, not thread safe.
 */
public class SchemaScope internal constructor(
    private val values: ValueRegistry,
    private val declared: LinkedHashMap<String, SchemaField> = LinkedHashMap(),
    private val groups: MutableList<Set<String>> = ArrayList(),
) {
    /** A key of the section. */
    public fun key(
        name: String,
        type: SchemaType,
        required: Boolean = false,
        default: Any? = null,
        requiresFeature: String? = null,
    ) {
        add(name, SchemaField(type, required, default, requiresFeature))
    }

    /**
     * A key whose value is a map of [name] with nested keys. With [defaults], an absent section is filled with the
     * defaults of its keys (R-SCM-08).
     */
    public fun key(
        name: String,
        required: Boolean = false,
        requiresFeature: String? = null,
        defaults: Boolean = false,
        block: SchemaScope.() -> Unit,
    ) {
        key(name, section(block), required, SectionDefaults.takeIf { defaults }, requiresFeature)
    }

    /**
     * The section holds exactly one of [keys] (R-SCM-07); none or several is `QL-CFG-025`.
     * @throws IllegalArgumentException when fewer than two keys are given.
     */
    public fun exactlyOne(vararg keys: String) {
        require(keys.toSet().size >= 2) { "exactlyOne needs at least two different keys" }
        groups += keys.toSet()
    }

    /** A key whose value is a map of keys the config author chooses, such as `params`; every value is [value]. */
    public fun open(
        name: String,
        value: SchemaType = Anything,
        requiresFeature: String? = null,
    ) {
        key(name, MapOf(value), requiresFeature = requiresFeature)
    }

    /** A nested section, for a value that is used in several keys. */
    public fun section(block: SchemaScope.() -> Unit): SectionOf = SchemaScope(values).apply(block).build()

    /** The section [SchemaRegistry.define] registers under [name]; it may be defined after this call (R-SCM-06). */
    public fun ref(name: String): SchemaType = RefOf(name)

    /** Text such as `x`. */
    public fun text(): SchemaType = ValueOf(values.text)

    /** `true` or `false`. */
    public fun bool(): SchemaType = ValueOf(values.boolean)

    /** A whole number, bounded by [range] when it is narrower than every whole number. */
    public fun int(range: IntRange = Int.MIN_VALUE..Int.MAX_VALUE): SchemaType = ValueOf(values.integer, range)

    /** A decimal number such as `0.5`. */
    public fun decimal(): SchemaType = ValueOf(values.decimal)

    /** A duration such as `30s` or `1h30m` (R-VAL-02). */
    public fun duration(): SchemaType = ValueOf(values.duration)

    /** A speed such as `6/s`. */
    public fun rate(): SchemaType = ValueOf(values.rate)

    /** A count per a unit of the consumer, such as `6/4b`. */
    public fun ratio(): SchemaType = ValueOf(values.ratio)

    /** A range of numbers such as `3..6` (R-VAL-03). */
    public fun numberRange(): SchemaType = ValueOf(values.numberRange)

    /** A range of durations such as `0.8s..2.5s`. */
    public fun durationRange(): SchemaType = ValueOf(values.durationRange)

    /** A distribution such as `normal(1.0, 0.1)`. */
    public fun distribution(): SchemaType = ValueOf(values.distribution)

    /** A chance such as `0.05` or `5%`. */
    public fun chance(): SchemaType = ValueOf(values.chance)

    /** An id such as `minecraft:barrel` or `plain`. */
    public fun id(): SchemaType = ValueOf(values.id)

    /** A tag such as `#manna:open`. */
    public fun tag(): SchemaType = ValueOf(values.tag)

    /** A color such as `#ff9f1a` or `gold`. */
    public fun color(): SchemaType = ValueOf(values.color)

    /** A time of day such as `18:00`. */
    public fun time(): SchemaType = ValueOf(values.time)

    /** A day of the week such as `SAT`. */
    public fun dayOfWeek(): SchemaType = ValueOf(values.dayOfWeek)

    /** A cron expression such as `0 18 * * FRI` (R-VAL-04). */
    public fun cron(): SchemaType = ValueOf(values.cron)

    /** A window of the day such as `22:00-02:00` (R-VAL-05). */
    public fun timeWindow(): SchemaType = ValueOf(values.timeWindow)

    /** A value of a type the consumer registered in the [ValueRegistry]. */
    public fun type(type: ValueType<*>): SchemaType = ValueOf(type)

    /** One of [options]. */
    public fun choice(vararg options: String): SchemaType = ChoiceOf(options.toSet())

    /** A list whose items are [item]. */
    public fun list(item: SchemaType): SchemaType = ListOf(item)

    /** A map of the author's keys whose values are [value]. */
    public fun map(value: SchemaType): SchemaType = MapOf(value)

    /** A value of any of [options]. */
    public fun anyOf(vararg options: SchemaType): SchemaType = AnyOf(options.toList())

    /** A value the schema does not check. */
    public fun any(): SchemaType = Anything

    /** An `on:` block whose actions belong to the consumer's [events] (R-ACT-05). */
    public fun handlers(events: Collection<String> = emptyList()): SchemaType = HandlersOf(events.toSet())

    /** The section declared so far; the registry of R-SCM-03 reads it after its block ran. */
    internal fun build(): SectionOf {
        groups.flatten().forEach {
            require(
                it in declared,
            ) { "exactlyOne names the key \"$it\", which is not declared" }
        }
        return SectionOf(declared.toMap(), groups.toList())
    }

    private fun add(
        name: String,
        field: SchemaField,
    ) {
        field.default?.let { default ->
            val problem = defaultProblem(field.type, default)
            require(problem == null) { "the default of the key \"$name\" is not valid: $problem" }
        }
        require(declared.put(name, field) == null) { "the key \"$name\" is declared twice" }
    }
}
