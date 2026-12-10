package dev.roxandi.quill.core

// The keys of R-CFG-15, in the order they apply.
private const val OVERRIDE = "override"
private const val ADD = "add"
private const val REMOVE = "remove"
private val OPERATIONS = setOf(OVERRIDE, ADD, REMOVE)

// A list element with this key is found by its value, as an element `{ graze: … }` is found by its only key.
private const val ID = "id"

private const val MISSING_HINT = "a path names keys that the layers before this one already have"

/**
 * The path operations of R-CFG-15: a layer is merged without its `override`, `add` and `remove` keys, then they change
 * the result in that order. A path is keys separated by dots; a key not found in a map is looked up in the maps under
 * [containers], and in a list it names the element `{ key: … }` or the element whose `id` is the key.
 */
internal class PathOps(
    private val merger: Merger,
    private val containers: Set<String>,
    private val sink: DiagnosticSink,
) {
    /** [layer] merged over [base], then its operations applied. */
    fun merge(
        base: MapNode,
        layer: MapNode,
    ): MapNode {
        var tree = merger.merge(base, MapNode(layer.entries - OPERATIONS, layer.pos))
        operations(layer, OVERRIDE).forEach { (path, value) ->
            tree = change(tree, OVERRIDE, path) { node, key -> slot(node, key)?.put?.invoke(value) }
        }
        operations(layer, ADD).forEach { (path, value) ->
            tree = change(tree, ADD, path) { node, key -> add(node, key, value) }
        }
        operations(layer, REMOVE).forEach { (path, _) ->
            tree = change(tree, REMOVE, path) { node, key -> slot(node, key)?.drop?.invoke() }
        }
        return tree
    }

    /** The paths of the operation [name] of [layer] with their values; a path of a remove is its own value. */
    private fun operations(
        layer: MapNode,
        name: String,
    ): List<Pair<ScalarNode, RawNode>> {
        val node = layer[name] ?: return emptyList()
        return when {
            name == REMOVE -> {
                ((node as? ListNode)?.items ?: listOf(node)).mapNotNull { path ->
                    (path as? ScalarNode)?.takeUnless { it.type == ScalarType.NULL }?.let { it to it }
                        ?: wrong(path, "remove takes a list of paths")
                }
            }

            node is MapNode -> {
                node.entries.values.map { it.key to it.value }
            }

            else -> {
                listOfNotNull(wrong(node, "$name takes a map of paths to values"))
            }
        }
    }

    /** [tree] with the last segment of [path] changed by [last]; a missing path is QL-CFG-015 and changes nothing. */
    private fun change(
        tree: MapNode,
        operation: String,
        path: ScalarNode,
        last: (RawNode, String) -> RawNode?,
    ): MapNode {
        val segments = path.value.split('.')
        if (segments.any { it.isEmpty() }) return wrong(path, "a path is keys separated by single dots") ?: tree
        val changed =
            walk(tree, segments, last) ?: tree.also {
                val message = "$operation: there is no path \"${path.value}\""
                sink.report(Diagnostic(DiagnosticCode.PATH_NOT_FOUND, message, path.pos, MISSING_HINT))
            }
        return changed as MapNode
    }

    private fun walk(
        node: RawNode,
        path: List<String>,
        last: (RawNode, String) -> RawNode?,
    ): RawNode? {
        if (path.size == 1) return last(node, path[0])
        return slot(node, path[0])?.let { slot -> walk(slot.value, path.drop(1), last)?.let(slot.put) }
    }

    /** A map is merged into a map, a list appended to a list; a key a map does not have is created. */
    private fun add(
        node: RawNode,
        key: String,
        value: RawNode,
    ): RawNode? {
        val slot = slot(node, key) ?: return (node as? MapNode)?.let { withEntry(it, key, value) }
        val old = slot.value
        return when {
            old is MapNode && value is MapNode -> slot.put(merger.merge(old, value))
            old is ListNode && value is ListNode -> slot.put(ListNode(old.items + value.items, value.pos))
            else -> wrong(value, "add merges a map into a map or appends a list to a list") ?: node
        }
    }

    /** Where [key] is in [node]: its value, and how to replace or delete it there. */
    private class Slot(
        val value: RawNode,
        val put: (RawNode) -> RawNode,
        val drop: () -> RawNode,
    )

    private fun slot(
        node: RawNode,
        key: String,
    ): Slot? =
        when (node) {
            is MapNode -> mapSlot(node, key)
            is ListNode -> listSlot(node, key)
            is ScalarNode -> null
        }

    private fun mapSlot(
        map: MapNode,
        key: String,
    ): Slot? {
        direct(map, key)?.let { return it }
        return containers.firstNotNullOfOrNull { name ->
            val inner = (map[name] as? MapNode)?.let { direct(it, key) }
            inner?.let {
                Slot(
                    it.value,
                    { value -> withEntry(map, name, it.put(value)) },
                    { withEntry(map, name, it.drop()) },
                )
            }
        }
    }

    private fun direct(
        map: MapNode,
        key: String,
    ): Slot? =
        map[key]?.let { value ->
            Slot(value, { withEntry(map, key, it) }, { MapNode(map.entries - key, map.pos) })
        }

    private fun listSlot(
        list: ListNode,
        key: String,
    ): Slot? {
        val (index, found) =
            list.items.withIndex().firstNotNullOfOrNull { (i, item) -> element(item, key)?.let { i to it } }
                ?: return null
        val item = list.items[index] as MapNode
        val named = item.entries.keys == setOf(key)

        val put = { value: RawNode -> ListNode(list.items.toMutableList().also { it[index] = value }, list.pos) }
        return Slot(
            found,
            { put(if (named) withEntry(item, key, it) else it) },
            { ListNode(list.items.filterIndexed { i, _ -> i != index }, list.pos) },
        )
    }

    private fun wrong(
        node: RawNode,
        message: String,
    ): Nothing? {
        sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, node.pos))
        return null
    }
}

/** The value of the element `{ key: value }`, or the element whose `id` is [key]. */
private fun element(
    node: RawNode,
    key: String,
): RawNode? {
    val map = node as? MapNode ?: return null
    return when {
        map.entries.keys == setOf(key) -> map[key]
        (map[ID] as? ScalarNode)?.value == key -> map
        else -> null
    }
}

private fun withEntry(
    map: MapNode,
    key: String,
    value: RawNode,
): MapNode {
    val entries = LinkedHashMap(map.entries)
    entries[key] =
        entries[key]?.copy(value = value) ?: MapEntry(ScalarNode(key, ScalarType.STRING, value.pos), value)
    return MapNode(entries, map.pos)
}
