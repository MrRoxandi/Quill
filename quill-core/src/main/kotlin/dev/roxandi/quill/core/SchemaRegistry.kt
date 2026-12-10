package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry

/**
 * The schemas of the file categories, filled by the core and by the modules of the consumer before any content is
 * compiled (R-SCM-03). A module registers its keys even when the plugin that reads them is absent, so that a config
 * using them gets a clear warning (R-SCM-05).
 *
 * Registration is a setup step, not thread safe.
 */
public class SchemaRegistry(
    /** The value types the schema vocabulary of [SchemaScope] reads, with the units of the consumer (R-VAL-02). */
    public val values: ValueRegistry = ValueRegistry(),
    private val hasFeature: (String) -> Boolean = { true },
) {
    private val sections = LinkedHashMap<String, SectionOf>()

    /** The names of the registered categories. */
    public val names: Set<String>
        get() = sections.keys.toSet()

    /**
     * Registers the schema of [name].
     * @throws IllegalArgumentException when the category already has a schema.
     */
    public fun schema(
        name: String,
        block: SchemaScope.() -> Unit,
    ) {
        require(name !in sections) { "the section \"$name\" is registered twice" }
        sections[name] = SectionOf(SchemaScope(values).apply(block).keys())
    }

    /**
     * Adds keys to the schema of [name], which lets a module extend a section of the core (R-SCM-03).
     * @throws IllegalArgumentException when the category has no schema yet or a key is declared twice.
     */
    public fun extend(
        name: String,
        block: SchemaScope.() -> Unit,
    ) {
        val old = sections[name]
        require(old != null) { "the section \"$name\" is not registered, so it cannot be extended" }
        val scope = SchemaScope(values, LinkedHashMap(old.fields))
        scope.block()
        sections[name] = SectionOf(scope.keys())
    }

    /** The schema of [name], or null when the category has none. */
    public fun section(name: String): SectionOf? = sections[name]

    internal fun has(feature: String?): Boolean = feature == null || hasFeature(feature)
}
