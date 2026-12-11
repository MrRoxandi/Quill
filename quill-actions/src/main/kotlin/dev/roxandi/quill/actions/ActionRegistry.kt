package dev.roxandi.quill.actions

import dev.roxandi.quill.core.value.ValueType
import kotlin.reflect.KClass

// A word of the DSL: a mechanic, a targeter or an event, optionally namespaced (`shop:open`).
private val NAME = Regex("[A-Za-z0-9_.:-]+")

/** A mechanic that an action string may call, such as `sound` (R-ACT-01). */
public data class MechanicDef(
    /** The word in the action string. */
    public val name: String,
    /** The arguments it takes: the name and the type of each, such as `"text" to values.text`. */
    public val args: Map<String, ValueType<*>> = emptyMap(),
    /** The targeters it accepts; empty means every registered one. */
    public val targeters: Set<String> = emptySet(),
)

/** A targeter that names the subjects of an action, such as `@here` (R-ACT-01). */
public data class TargeterDef(
    /** The word after `@` in the action string. */
    public val name: String,
    /** The arguments it takes, such as `"r" to values.decimal`. */
    public val args: Map<String, ValueType<*>> = emptyMap(),
)

/** An event of the `on:` block, such as `tick{every=5s}` (R-ACT-01, R-ACT-05). */
public data class EventDef(
    /** The word of the key in the `on:` block. */
    public val name: String,
    /** The arguments it takes, such as `"every" to values.duration`. */
    public val args: Map<String, ValueType<*>> = emptyMap(),
    /** The variables it gives to the conditions and substitutions of its actions (R-ACT-06). */
    public val provides: Map<String, KClass<*>> = emptyMap(),
)

/**
 * The mechanics, targeters and events of a consumer (R-ACT-01), registered once before any content is compiled.
 * Registration is a setup step, not thread safe; a repeated name is an error there, not a diagnostic.
 */
public class ActionRegistry {
    private val mechanics = LinkedHashMap<String, MechanicDef>()
    private val targeters = LinkedHashMap<String, TargeterDef>()
    private val events = LinkedHashMap<String, EventDef>()

    /**
     * Adds a mechanic. The name `delay` is reserved: a `delay{…}` line is the scheduler of R-ACT-08, never a mechanic.
     * @throws IllegalArgumentException when the name is `delay`, or the name is not valid or already registered.
     */
    public fun mechanic(definition: MechanicDef) {
        require(definition.name != "delay") { "\"delay\" is reserved for the delay of an action list" }
        add(mechanics, definition.name, definition)
        definition.targeters.forEach { requireName(it, "targeter") }
    }

    /** Adds a targeter. */
    public fun targeter(definition: TargeterDef) {
        add(targeters, definition.name, definition)
    }

    /** Adds an event. */
    public fun event(definition: EventDef) {
        add(events, definition.name, definition)
        definition.provides.keys.forEach { requireName(it, "variable") }
    }

    internal fun mechanic(name: String): MechanicDef? = mechanics[name]

    internal fun targeter(name: String): TargeterDef? = targeters[name]

    internal fun event(name: String): EventDef? = events[name]

    /** The registered mechanic names, for the hint of `QL-ACT-011`. */
    internal val mechanicNames: Set<String> get() = mechanics.keys

    /** The registered targeter names, for the hint of `QL-ACT-011`. */
    internal val targeterNames: Set<String> get() = targeters.keys

    /** The registered event names, for the hint of `QL-ACT-011`. */
    internal val eventNames: Set<String> get() = events.keys

    private fun <T> add(
        into: MutableMap<String, T>,
        name: String,
        definition: T,
    ) {
        requireName(name, "name")
        require(into.put(name, definition) == null) { "$name is registered twice" }
    }
}

private fun requireName(
    name: String,
    kind: String,
) {
    require(NAME.matches(name)) { "\"$name\" is not a valid $kind" }
}
