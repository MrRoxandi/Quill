package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.describe
import dev.roxandi.quill.core.value.shorten

// What a file says about itself rather than about its values, so no schema declares them (R-CFG-02, R-CFG-12).
private val HEADER = setOf("id", "abstract", "extends", "params", "config-version")

/**
 * Checks a merged file against the schema of its category: an unknown key is `QL-CFG-020` (R-SCM-01), a wrong value
 * `QL-CFG-021`, a missing required key `QL-CFG-022` (R-SCM-02) and a key that needs an absent feature `QL-CFG-030`
 * (R-SCM-05). A wrong value stays in the tree, because its error already stops the reload; the keys of an absent
 * feature are dropped, because the rest of the rule still loads.
 *
 * One instance serves one compilation; it keeps no state between files.
 */
public class SchemaValidator(
    private val registry: SchemaRegistry,
    private val sink: DiagnosticSink,
) {
    /**
     * [root] as the section of [category], with the defaults of absent keys filled in and the keys of absent features
     * dropped. A category without a schema is returned as it is.
     */
    public fun validate(
        category: String,
        root: MapNode,
    ): MapNode {
        val section = registry.section(category) ?: return root
        return section(root, section, HEADER).first
    }

    /** The section without the keys that are off, and whether a required one is among them: the rule is then off. */
    private fun section(
        node: MapNode,
        type: SectionOf,
        header: Set<String> = emptySet(),
    ): Pair<MapNode, Boolean> {
        val entries = LinkedHashMap<String, MapEntry>()
        var off = false
        node.entries.forEach { (name, entry) ->
            val field = type.fields[name] ?: header.takeIf { name in it }?.let { SchemaField(Anything) }
            val value = checked(name, entry, field, type.fields.keys)
            // A required key that is off makes the whole rule impossible.
            if (value == null && field?.required == true) off = true
            if (value != null) entries[name] = MapEntry(entry.key, value)
        }
        defaults(node, type, entries)
        type.exactlyOne.forEach { keys -> one(node, keys, entries) }
        return MapNode(entries, node.pos) to off
    }

    /** Of [keys], exactly one is in the section after its defaults (R-SCM-07). */
    private fun one(
        node: MapNode,
        keys: Set<String>,
        entries: Map<String, MapEntry>,
    ) {
        val present = keys.filter { it in entries }
        if (present.size == 1) return
        val listed = keys.joinToString { "\"$it\"" }
        val (message, pos) =
            if (present.isEmpty()) {
                "one of $listed is needed" to node.pos
            } else {
                "only one of $listed is allowed, got ${present.joinToString { "\"$it\"" }}" to
                    checkNotNull(entries[present[1]]).key.pos
            }
        sink.report(Diagnostic(DiagnosticCode.EXACTLY_ONE, message, pos, "keep exactly one of $listed"))
    }

    /** One key of a section; the value of an unknown key stays as it is, and an absent feature takes its key away. */
    private fun checked(
        name: String,
        entry: MapEntry,
        field: SchemaField?,
        known: Collection<String>,
    ): RawNode? =
        when {
            field == null -> {
                sink.unknown(name, entry, known)
                entry.value
            }

            !registry.has(field.feature) -> {
                sink.feature(field.feature.orEmpty(), entry.key.pos)
                null
            }

            else -> {
                check(entry.value, field.type)
            }
        }

    /** The defaults of the keys the file leaves out; a required key that has none is an error (R-SCM-02). */
    private fun defaults(
        node: MapNode,
        type: SectionOf,
        entries: LinkedHashMap<String, MapEntry>,
    ) {
        type.fields.forEach { (name, field) ->
            if (name in node.entries || !registry.has(field.feature)) return@forEach
            val default = field.default
            when {
                default == SectionDefaults -> {
                    // An absent section gets the defaults of its own keys (R-SCM-08).
                    val section = sectionOf(field.type)
                    entries[name] = MapEntry(key(name, node.pos), section(MapNode(emptyMap(), node.pos), section).first)
                }

                default != null -> {
                    // A default fills the tree before the required keys are checked (R-SCM-02).
                    entries[name] = MapEntry(key(name, node.pos), raw(default, node.pos))
                }

                field.required -> {
                    sink.report(
                        Diagnostic(DiagnosticCode.REQUIRED_KEY, "missing key \"$name\"", node.pos, REQUIRED_HINT),
                    )
                }
            }
        }
    }

    /** The node checked as [type], or null when it is a rule that is off for lack of a feature. */
    private fun check(
        node: RawNode,
        type: SchemaType,
    ): RawNode? =
        when (type) {
            Anything -> {
                node
            }

            is ValueOf -> {
                value(node, type)
            }

            is ChoiceOf -> {
                choice(node, type)
            }

            is ListOf -> {
                if (node is ListNode) {
                    ListNode(node.items.mapNotNull { check(it, type.item) }, node.pos)
                } else {
                    sink.wrong(node, "a list")
                }
            }

            is MapOf -> {
                if (node is MapNode) {
                    val entries = LinkedHashMap<String, MapEntry>()
                    node.entries.forEach { (name, entry) ->
                        check(entry.value, type.value)?.let { entries[name] = MapEntry(entry.key, it) }
                    }
                    MapNode(entries, node.pos)
                } else {
                    sink.wrong(node, "a map")
                }
            }

            is SectionOf, is RefOf -> {
                if (node is MapNode) {
                    val (checked, off) = section(node, sectionOf(type))
                    checked.takeUnless { off }
                } else {
                    sink.wrong(node, "a map")
                }
            }

            is HandlersOf -> {
                handlers(node)
            }

            is AnyOf -> {
                anyOf(node, type)
            }
        }

    private fun value(
        node: RawNode,
        type: ValueOf,
    ): RawNode {
        val parsed = type.type.parse(node, sink)
        val range = type.range
        if (parsed is Int && range != null && parsed !in range) {
            val message = "expected a whole number from ${range.first} to ${range.last}, got ${describe(node)}"
            sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, node.pos, "for example: ${range.first}"))
        }
        return node
    }

    private fun choice(
        node: RawNode,
        type: ChoiceOf,
    ): RawNode {
        val text = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value
        if (text !in type.options) {
            sink.report(
                Diagnostic(
                    DiagnosticCode.VALUE_TYPE,
                    "expected one of ${type.options.joinToString()}, got ${describe(node)}",
                    node.pos,
                    text?.let { closestMatch(it, type.options) }?.let { "did you mean \"$it\"?" },
                ),
            )
        }
        return node
    }

    /** An event with a list of actions; `~` deletes an inherited event (R-ACT-05). */
    private fun handlers(node: RawNode): RawNode {
        if (node !is MapNode) return sink.wrong(node, "a map of events to actions")
        node.entries.values.forEach { entry ->
            val value = entry.value
            if (value !is ListNode && !(value is ScalarNode && value.type == ScalarType.NULL)) {
                sink.wrong(value, "a list of actions")
            }
        }
        return node
    }

    /** The section [type] is, or the one it refers to (R-SCM-06). */
    private fun sectionOf(type: SchemaType): SectionOf =
        when (type) {
            is SectionOf -> type
            is RefOf -> checkNotNull(registry.definition(type.name)) { "the section \"${type.name}\" is not defined" }
            else -> error("$type is not a section")
        }

    /** The first option that accepts [node] without an error; the only fitting one explains its own mistake. */
    private fun anyOf(
        node: RawNode,
        type: AnyOf,
    ): RawNode? {
        val fitting = type.options.filter { fits(node, it) }
        val only = fitting.singleOrNull()
        if (only != null) return check(node, only)
        val match =
            fitting.firstNotNullOfOrNull { option ->
                val probe = DiagnosticSink()
                val checked = SchemaValidator(registry, probe).check(node, option)
                if (probe.hasErrors()) null else probe.diagnostics to checked
            }
        return if (match == null) {
            // No option fits the shape at all: the first one that takes this shape tells its own mistake best.
            fitting.firstOrNull()?.let { check(node, it) } ?: sink.wrong(node, "a value this key accepts")
        } else {
            sink.report(match.first)
            match.second
        }
    }
}

private const val REQUIRED_HINT = "set it in the file or in a template it extends"

private const val FEATURE_HINT = "the key is turned off until the feature is available"

private fun DiagnosticSink.unknown(
    name: String,
    entry: MapEntry,
    known: Collection<String>,
) {
    val hint = closestMatch(name, known)?.let { "did you mean \"$it\"?" }
    report(Diagnostic(DiagnosticCode.UNKNOWN_KEY, "unknown key \"${shorten(name)}\"", entry.key.pos, hint))
}

private fun DiagnosticSink.feature(
    name: String,
    pos: SourcePos,
) {
    report(Diagnostic(DiagnosticCode.FEATURE_UNAVAILABLE, "$name is required", pos, FEATURE_HINT))
}

// The value is returned, so that the tree stays whole: its error already stops the reload.
private fun DiagnosticSink.wrong(
    node: RawNode,
    expected: String,
    hint: String? = null,
): RawNode {
    report(Diagnostic(DiagnosticCode.VALUE_TYPE, "expected $expected, got ${describe(node)}", node.pos, hint))
    return node
}

private fun fits(
    node: RawNode,
    type: SchemaType,
): Boolean =
    when (type) {
        Anything -> true
        is ValueOf, is ChoiceOf -> node is ScalarNode
        is ListOf -> node is ListNode
        is MapOf, is SectionOf, is RefOf, is HandlersOf -> node is MapNode
        is AnyOf -> type.options.any { fits(node, it) }
    }

/**
 * Why [default] is not a value of [type], or null when it is one. A key's default is checked once, when the key is
 * declared (R-SCM-02), so a wrong default fails at registration instead of in every file that leaves the key out.
 */
internal fun defaultProblem(
    type: SchemaType,
    default: Any,
): String? =
    if (default == SectionDefaults) {
        sectionDefaultsProblem(type)
    } else {
        valueDefaultProblem(type, default)
    }

// Not a reference: its section may not be defined yet, and it could fill itself without end.
private fun sectionDefaultsProblem(type: SchemaType): String? =
    if (type is SectionOf) {
        type.fields.entries
            .firstOrNull { (_, field) -> field.required && field.default == null }
            ?.let { "the section has the required key \"${it.key}\" without a default" }
    } else {
        "SectionDefaults is the default of a section declared in place"
    }

private fun valueDefaultProblem(
    type: SchemaType,
    default: Any,
): String? =
    when (type) {
        is ValueOf -> {
            valueProblem(type, default)
        }

        is ChoiceOf -> {
            val options = type.options.joinToString()
            if (default.toString() in type.options) null else "expected one of $options, got $default"
        }

        else -> {
            null
        }
    }

private fun valueProblem(
    type: ValueOf,
    default: Any,
): String? {
    val probe = DiagnosticSink()
    val node = raw(default, SourcePos("default", 1, 1))
    val parsed = type.type.parse(node, probe)
    val range = type.range
    return when {
        probe.hasErrors() -> {
            probe.diagnostics.first().message
        }

        parsed is Int && range != null && parsed !in range -> {
            "expected a whole number from ${range.first} to ${range.last}, got $default"
        }

        else -> {
            null
        }
    }
}

/** The key of [name] at [pos] when a default of the schema is written into the tree. */
private fun key(
    name: String,
    pos: SourcePos,
): ScalarNode = ScalarNode(name, ScalarType.STRING, pos)

/** A default of the DSL as a node; it holds no position of its own, so it takes the one of its section. */
private fun raw(
    value: Any,
    pos: SourcePos,
): RawNode =
    when (value) {
        is RawNode -> value
        is Int -> ScalarNode(value.toString(), ScalarType.INT, pos)
        is Long -> ScalarNode(value.toString(), ScalarType.INT, pos)
        is Double -> ScalarNode(value.toString(), ScalarType.FLOAT, pos)
        is Boolean -> ScalarNode(value.toString(), ScalarType.BOOL, pos)
        is String -> ScalarNode(value, ScalarType.STRING, pos)
        is List<*> -> ListNode(value.map { raw(it ?: error(DEFAULT_LIMIT), pos) }, pos)
        else -> error(DEFAULT_LIMIT)
    }

private const val DEFAULT_LIMIT =
    "a default is a whole number, a decimal, a text, a boolean, a list of those or a node"
