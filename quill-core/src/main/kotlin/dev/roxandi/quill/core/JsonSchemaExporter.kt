package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueType

private const val DRAFT = "https://json-schema.org/draft/2020-12/schema"

// `list+`, `list-` and `map!` of R-CFG-07.
private const val OPERATOR_KEY = """^.+[+!-]$"""

// A value taken from a template: `~`, a changed number such as `*1.5`, or a parameter such as `${lock}`.
private const val INHERITED_PATTERN = """^([*+-]\d+(\.\d+)?|.*\$\{.*)$"""

private const val INHERITED = "inherited"

// The prefix of a defined section in `$defs`, so that a section named "inherited" does not take its place.
private const val SECTION = "section-"

// A number or a boolean as JSON writes it.
private val JSON_LITERAL = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?|true|false""")

/**
 * The JSON Schema (draft 2020-12) of a category of R-SCM-04, for completion and checks in an editor. A file takes keys
 * from templates and changes them with the merge operators of R-CFG-07, so the schema requires no key and must not
 * refuse a file that the compiler accepts.
 */
public class JsonSchemaExporter(
    private val registry: SchemaRegistry,
) {
    /** The JSON Schema of [category], or null when the category has no schema. */
    public fun export(category: String): String? {
        val section = registry.section(category) ?: return null
        registry.checkReferences()
        val document =
            linkedMapOf<String, Any>(
                "\$schema" to DRAFT,
                "\$defs" to
                    mapOf(INHERITED to inheritedDefinition()) +
                    registry.defined.associate {
                        SECTION + it to
                            sectionShape(checkNotNull(registry.definition(it)), false)
                    },
            )
        document += sectionShape(section, top = true)
        return json(document, "") + "\n"
    }

    /** The JSON Schema of every registered category by its name. */
    public fun exportAll(): Map<String, String> =
        registry.names.sorted().associateWith { checkNotNull(export(it)) { "no schema for \"$it\"" } }

    private fun inheritedDefinition(): Map<String, Any> =
        mapOf(
            "description" to "A value taken from a template, deleted with ~ or changed with *1.5, +5 or -5.",
            "anyOf" to listOf(mapOf("type" to "null"), mapOf("type" to "string", "pattern" to INHERITED_PATTERN)),
        )

    private fun shape(type: SchemaType): Map<String, Any> =
        when (type) {
            Anything -> {
                emptyMap()
            }

            is ValueOf -> {
                value(type)
            }

            is ChoiceOf -> {
                mapOf("enum" to type.options.toList())
            }

            is ListOf -> {
                mapOf("type" to "array", "items" to inheritable(type.item))
            }

            is MapOf -> {
                mapOf(
                    "type" to "object",
                    "patternProperties" to mapOf(OPERATOR_KEY to emptyMap<String, Any>()),
                    "additionalProperties" to inheritable(type.value),
                )
            }

            is SectionOf -> {
                sectionShape(type, top = false)
            }

            is RefOf -> {
                mapOf("\$ref" to "#/\$defs/$SECTION${type.name}")
            }

            is HandlersOf -> {
                handlers(type)
            }

            is AnyOf -> {
                mapOf("anyOf" to type.options.map(::shape))
            }
        }

    private fun sectionShape(
        type: SectionOf,
        top: Boolean,
    ): Map<String, Any> {
        val properties = LinkedHashMap<String, Any>()
        if (top) properties += header()
        type.fields.forEach { (name, field) ->
            val shape = LinkedHashMap(inheritable(field.type))
            field.feature?.let { shape["description"] = "Needs $it." }
            // SectionDefaults is a rule of the compiler, not a value an editor can show.
            field.default?.takeUnless { it == SectionDefaults }?.let {
                shape["default"] =
                    (it as? RawNode)?.let(::plain) ?: it
            }
            properties[name] = shape
        }
        // No additionalProperties: an unknown key is a warning of the compiler (QL-CFG-020), not an error.
        return mapOf(
            "type" to "object",
            "properties" to properties,
            "patternProperties" to mapOf(OPERATOR_KEY to emptyMap<String, Any>()),
        )
    }

    private fun header(): Map<String, Any> =
        linkedMapOf(
            "id" to inheritable(ValueOf(registry.values.text)),
            "abstract" to inheritable(ValueOf(registry.values.boolean)),
            "extends" to
                mapOf(
                    "anyOf" to
                        listOf(
                            inheritable(ValueOf(registry.values.text)),
                            mapOf("type" to "array", "items" to inheritable(ValueOf(registry.values.text))),
                        ),
                ),
            "params" to inheritable(MapOf(Anything)),
            "config-version" to inheritable(ValueOf(registry.values.integer)),
        )

    private fun handlers(type: HandlersOf): Map<String, Any> {
        val actions: Map<String, Any> = mapOf("anyOf" to listOf(mapOf("type" to "array"), mapOf("type" to "null")))
        return mapOf(
            "type" to "object",
            "properties" to type.events.associateWith { actions },
            "additionalProperties" to actions,
        )
    }

    private fun value(type: ValueOf): Map<String, Any> {
        val described = type.type.schema
        val shape = LinkedHashMap<String, Any>()
        shape["type"] = jsonType(type.type)
        shape["description"] = described.description
        described.pattern?.let { shape["pattern"] = it }
        type.range?.takeUnless { it == Int.MIN_VALUE..Int.MAX_VALUE }?.let {
            shape["minimum"] = it.first
            shape["maximum"] = it.last
        }
        return shape
    }

    // Text takes any single value, as a YAML string, number or boolean does.
    private fun jsonType(type: ValueType<*>): Any =
        if (type === registry.values.text) listOf("string", "number", "boolean") else type.schema.type

    private fun inheritable(type: SchemaType): Map<String, Any> =
        mapOf("anyOf" to listOf(shape(type), mapOf("\$ref" to "#/\$defs/$INHERITED")))
}

// A default written in YAML: a scalar as its value (a number or boolean as itself), a map or a list in the same shape.
private fun plain(node: RawNode): Any =
    when (node) {
        is ScalarNode -> {
            when {
                node.type == ScalarType.NULL -> Literal("null")
                node.type != ScalarType.STRING && JSON_LITERAL.matches(node.value) -> Literal(node.value)
                else -> node.value
            }
        }

        is ListNode -> {
            node.items.map(::plain)
        }

        is MapNode -> {
            node.entries.mapValues { plain(it.value.value) }
        }
    }

// Written as it is, without the quotes of a string.
private class Literal(
    private val text: String,
) {
    override fun toString(): String = text
}

// No JSON library is on the whitelist of SPEC §10, and writing maps, lists and plain values is this short.
private fun json(
    value: Any,
    indent: String,
): String {
    val inner = "$indent  "

    fun block(
        lines: List<String>,
        open: Char,
        close: Char,
    ) = if (lines.isEmpty()) "$open$close" else lines.joinToString(",\n", "$open\n", "\n$indent$close") { inner + it }

    return when (value) {
        is Map<*, *> -> {
            block(value.entries.map { "${quoted(it.key as String)}: ${json(checkNotNull(it.value), inner)}" }, '{', '}')
        }

        is List<*> -> {
            block(value.map { json(checkNotNull(it), inner) }, '[', ']')
        }

        is String -> {
            quoted(value)
        }

        else -> {
            value.toString()
        }
    }
}

private fun quoted(text: String): String =
    text.asIterable().joinToString("", "\"", "\"") {
        when {
            it == '"' || it == '\\' -> "\\$it"
            it < ' ' -> "\\u%04x".format(it.code)
            else -> it.toString()
        }
    }
