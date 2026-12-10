package dev.roxandi.quill.core

/** The map of [text], which must parse into one; diagnostics fail the test with the file that broke. */
internal fun yaml(
    text: String,
    file: String = "test.yml",
): MapNode {
    val result = YamlLoader.load(file, text.trimIndent())
    check(result.diagnostics.isEmpty()) { "$file: ${result.diagnostics}" }
    return result.root as MapNode
}

/** The tree without positions, for comparing values. */
internal fun plain(node: RawNode?): Any? =
    when (node) {
        null -> null
        is ScalarNode -> if (node.type == ScalarType.NULL) null else node.value
        is ListNode -> node.items.map(::plain)
        is MapNode -> node.entries.mapValues { plain(it.value.value) }
    }

/** The tree as JSON, with the type of every scalar: the golden form of a merged tree (docs/TESTING.md §3). */
internal fun json(node: RawNode?): String = StringBuilder().also { dump(node, "", it) }.toString()

private fun dump(
    node: RawNode?,
    indent: String,
    out: StringBuilder,
) {
    when (node) {
        null -> {
            out.append("null")
        }

        is ScalarNode -> {
            out.append(scalar(node))
        }

        is ListNode -> {
            out.append("[\n")
            node.items.forEachIndexed { index, item ->
                out.append(indent).append("  ")
                dump(item, "$indent  ", out)
                out.append(if (index < node.items.lastIndex) ",\n" else "\n")
            }
            out.append(indent).append(']')
        }

        is MapNode -> {
            out.append("{\n")
            val entries = node.entries.values.toList()
            entries.forEachIndexed { index, entry ->
                out
                    .append(indent)
                    .append("  \"")
                    .append(entry.key.value)
                    .append("\": ")
                dump(entry.value, "$indent  ", out)
                out.append(if (index < entries.lastIndex) ",\n" else "\n")
            }
            out.append(indent).append('}')
        }
    }
}

private fun scalar(node: ScalarNode): String =
    when (node.type) {
        ScalarType.NULL -> "null"
        ScalarType.BOOL -> node.value.lowercase()
        ScalarType.INT, ScalarType.FLOAT -> node.value
        ScalarType.STRING -> quotedText(node.value)
    }

// JSON escapes the quote and the backslash; every other character is written as it is.
private fun quotedText(text: String): String =
    buildString {
        append('"')
        text.forEach { char ->
            when (char) {
                '"' -> append('\\').append('"')
                '\\' -> append('\\').append('\\')
                else -> append(char)
            }
        }
        append('"')
    }

internal fun List<Diagnostic>.codes() = map { it.code.id }
