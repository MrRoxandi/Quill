package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry

// What substitutions may add to one file, against parameters that multiply each other.
private const val MAX_ADDED_NODES = 100_000
private const val MAX_ADDED_CHARS = 1_000_000

private val REFERENCE = Regex("""\$\{([^{}]*)}""")
private val NAME = Regex("[A-Za-z0-9_.-]+")

/** How a value may be read, which is what makes a parameter's default its type (R-CFG-06). */
private enum class Kind {
    BOOL,
    NUMBER,
    DURATION,
    RATE,
    RATIO,
    RANGE,
    CHANCE,
    ID,
    TAG,
    COLOR,
    TIME,
    DAY_OF_WEEK,
    CRON,
    TIME_WINDOW,
    DISTRIBUTION,
    LIST,
    MAP,

    /** Any other single value: a text parameter takes whatever is written. */
    TEXT,
}

/**
 * `${name}` in the values of one file with its templates (R-CFG-06): a parameter first, then a constant of the
 * consumer. A value that is only a reference becomes the parameter itself, whatever its type; inside a longer string
 * a parameter is written as its text. One instance serves one file with its templates.
 */
internal class ParamSubstitutor(
    // A parameter hides a constant of the same name.
    private val constants: Map<String, RawNode>,
    private val values: ValueRegistry,
    private val sink: DiagnosticSink,
) {
    private val params = LinkedHashMap<String, RawNode>()
    private val kinds = HashMap<String, Set<Kind>>()

    // Names that a child declares first, and every name referred to: together they show misspellings.
    private val introduced = LinkedHashMap<String, SourcePos>()
    private val used = HashSet<String>()
    private var addedNodes = 0
    private var addedChars = 0
    private var overflow = false

    /**
     * A `params:` block; call from the base template to the file, so that a child overrides a name it repeats.
     * [child] tells that the block belongs to the file itself when it extends a template, or to a patch of it.
     */
    fun declare(
        block: RawNode,
        child: Boolean = false,
    ) {
        if (block !is MapNode) {
            sink.wrong(block.pos, "params must be a map of names to values")
            return
        }
        block.entries.values.forEach { declare(it, child) }
    }

    private fun declare(
        entry: MapEntry,
        child: Boolean,
    ) {
        val name = entry.key.value
        val value = entry.value
        val expected = kinds[name].orEmpty()
        val given = kindsOf(value, values)
        when {
            !NAME.matches(name) -> {
                sink.wrong(entry.key.pos, "not a parameter name: $name")
            }

            // A parameter that refers to another one is refused, as it is for constants.
            refers(value) -> {
                sink.wrong(value.pos, "the value of a parameter cannot contain \${…}")
            }

            // The first default fixes the type of a name.
            expected.isNotEmpty() && Kind.TEXT !in expected && expected.none(given::contains) -> {
                sink.wrong(value.pos, "parameter $name has another type than its default")
            }

            // A text parameter takes any single value, but not nothing.
            Kind.TEXT in expected && (given.isEmpty() || value !is ScalarNode) -> {
                sink.wrong(value.pos, "parameter $name must be a single value")
            }

            else -> {
                if (child && name !in params) introduced[name] = entry.key.pos
                params[name] = value
                if (expected.isEmpty()) kinds[name] = given
            }
        }
    }

    /**
     * Warnings `QL-CFG-014` for the names a child added that nothing refers to: most likely a misspelled parameter of
     * a template. Call after all layers are substituted.
     */
    fun warnUnused() {
        introduced.filterKeys { it !in used }.forEach { (name, pos) ->
            val message = "parameter $name is not declared by a template and is never used"
            val hint = closestMatch(name, (params.keys + used) - name)?.let { "did you mean \"$it\"?" }
            sink.report(Diagnostic(DiagnosticCode.UNUSED_PARAM, message, pos, hint ?: "check the spelling"))
        }
    }

    /** [tree] with every reference replaced; the tree itself is not changed. */
    fun substitute(tree: MapNode): MapNode =
        MapNode(tree.entries.mapValues { (_, entry) -> entry.copy(value = node(entry.value)) }, tree.pos)

    /** The parameters as they are after all `params:` blocks. */
    fun values(): Map<String, RawNode> = params.toMap()

    private fun node(node: RawNode): RawNode =
        when (node) {
            is MapNode -> substitute(node)
            is ListNode -> ListNode(node.items.map(::node), node.pos)
            is ScalarNode -> scalar(node)
        }

    private fun scalar(node: ScalarNode): RawNode {
        if (node.type != ScalarType.STRING || "\${" !in node.value) return node
        val whole = REFERENCE.matchEntire(node.value)
        return if (whole == null) interpolated(node) else value(whole.groupValues[1], node.pos) ?: node
    }

    private fun interpolated(node: ScalarNode): ScalarNode {
        var failed = false
        val text =
            REFERENCE.replace(node.value) { match ->
                val replacement = if (failed) null else textOf(match.groupValues[1], node.pos)
                if (replacement == null) failed = true
                replacement.orEmpty()
            }
        return if (failed) node else node.copy(value = text)
    }

    private fun value(
        name: String,
        at: SourcePos,
    ): RawNode? {
        used += name
        val found = params[name] ?: constants[name]
        return when {
            found == null -> {
                sink.report(Diagnostic(DiagnosticCode.UNKNOWN_PARAM, "unknown parameter \${$name}", at))
                null
            }

            // Parameters are checked when declared, so this is a constant.
            name !in params && refers(found) -> {
                sink.wrong(at, "constant \${$name} contains another \${…}")
                null
            }

            !charge(found, at) -> {
                null
            }

            else -> {
                found
            }
        }
    }

    // Inside a longer string a list is written as `[a, b]`; maps and nested lists are refused.
    private fun textOf(
        name: String,
        at: SourcePos,
    ): String? {
        val found = value(name, at) ?: return null
        val items = (found as? ListNode)?.items ?: listOf(found)
        val scalars = items.mapNotNull { (it as? ScalarNode)?.takeUnless { item -> item.type == ScalarType.NULL } }
        return when {
            scalars.size != items.size -> {
                sink.wrong(at, "\${$name} cannot be part of a string")
                null
            }

            found is ListNode -> {
                "[${scalars.joinToString { it.value }}]"
            }

            else -> {
                scalars.joinToString { it.value }
            }
        }
    }

    /** Counts what a substitution adds; stops walking as soon as the limit is passed. */
    private fun charge(
        node: RawNode,
        at: SourcePos,
    ): Boolean {
        if (!overflow) {
            addedNodes++
            if (node is ScalarNode) addedChars += node.value.length
            overflow = addedNodes > MAX_ADDED_NODES || addedChars > MAX_ADDED_CHARS
            if (overflow) sink.wrong(at, "parameters expand to too much text")
        }
        return !overflow && children(node).all { charge(it, at) }
    }
}

private fun DiagnosticSink.wrong(
    at: SourcePos,
    message: String,
) {
    report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, at))
}

private fun children(node: RawNode): List<RawNode> =
    when (node) {
        is ScalarNode -> emptyList()
        is ListNode -> node.items
        is MapNode -> node.entries.values.map { it.value }
    }

private fun refers(node: RawNode): Boolean =
    if (node is ScalarNode) REFERENCE.containsMatchIn(node.value) else children(node).any(::refers)

/** The types a value can be read as; empty for `~`, which accepts anything. */
private fun kindsOf(
    node: RawNode,
    values: ValueRegistry,
): Set<Kind> =
    when (node) {
        is ListNode -> setOf(Kind.LIST)
        is MapNode -> setOf(Kind.MAP)
        is ScalarNode -> scalarKinds(node, values)
    }

private fun scalarKinds(
    node: ScalarNode,
    values: ValueRegistry,
): Set<Kind> {
    if (node.type == ScalarType.NULL) return emptySet()
    // Every type reads text and refuses what it cannot: the probe keeps those refusals out of the real diagnostics.
    val probe = DiagnosticSink()
    val found =
        buildSet {
            if (node.type == ScalarType.BOOL) add(Kind.BOOL)
            if (node.type == ScalarType.INT || node.type == ScalarType.FLOAT) add(Kind.NUMBER)
            if (values.duration.parse(node, probe) != null) add(Kind.DURATION)
            if (values.rate.parse(node, probe) != null) add(Kind.RATE)
            if (values.ratio.parse(node, probe) != null) add(Kind.RATIO)
            if (values.numberRange.parse(node, probe) != null || values.durationRange.parse(node, probe) != null) {
                add(Kind.RANGE)
            }
            if (values.chance.parse(node, probe) != null) add(Kind.CHANCE)
            // A bare word is a valid id too, so only a namespaced one tells an id from a text.
            if (':' in node.value && values.id.parse(node, probe) != null) add(Kind.ID)
            if (values.tag.parse(node, probe) != null) add(Kind.TAG)
            addAll(writtenKinds(node, values, probe))
        }
    return found.ifEmpty { setOf(Kind.TEXT) }
}

// The kinds of the types that a text is read as, split from scalarKinds to keep each function simple.
private fun writtenKinds(
    node: ScalarNode,
    values: ValueRegistry,
    probe: DiagnosticSink,
): Set<Kind> =
    buildSet {
        if (values.color.parse(node, probe) != null) add(Kind.COLOR)
        if (values.time.parse(node, probe) != null) add(Kind.TIME)
        if (values.dayOfWeek.parse(node, probe) != null) add(Kind.DAY_OF_WEEK)
        if (values.cron.parse(node, probe) != null) add(Kind.CRON)
        if (values.timeWindow.parse(node, probe) != null) add(Kind.TIME_WINDOW)
        if (values.distribution.parse(node, probe) != null) add(Kind.DISTRIBUTION)
    }
