package dev.roxandi.quill.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

// The key that says which format a file has; every top-level file carries it (R-CFG-12).
private const val VERSION_KEY = "config-version"

private const val BACKUP = ".backup"

private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")

/**
 * One step of a config migration (R-CFG-12): the files of version [from] become files of version [to] by [transform].
 * The version key is written after the transform, so the transform reads the old version and writes only the content.
 */
public class ConfigMigration(
    /** The version the step starts from. */
    public val from: Int,
    /** The version the step ends at. */
    public val to: Int,
    /** The tree of the old version, turned into the tree of the new one; it throws when the file cannot be migrated. */
    public val transform: (MapNode) -> MapNode,
) {
    init {
        require(to > from) { "a migration goes from $from to a higher version, not to $to" }
    }
}

/**
 * Brings config files to the current `config-version` through a chain of [ConfigMigration] steps (R-CFG-12). Before a
 * file is written, a copy of it is put into `.backup/<yyyy-MM-dd_HH-mm>/` beside it; the file itself is rewritten
 * through the positions of its nodes, so its comments stay. A step that throws leaves the file untouched and reports
 * `QL-CFG-050`.
 */
public class ConfigMigrator(
    /** The steps; the chain starts at the version of the file and follows [ConfigMigration.from]. */
    private val migrations: List<ConfigMigration>,
    /** The source of the backup folder name, so that a test can pin it. */
    private val clock: Clock,
) {
    init {
        val duplicated =
            migrations
                .groupingBy { it.from }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicated.isEmpty()) { "more than one migration starts from version ${duplicated.first()}" }
    }

    /**
     * Migrates [file] in place; an empty list means it was written or needed no step, otherwise nothing changed.
     * Every guard of R-CFG-12 has a message of its own, so the guards read as the steps of a migration.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught", "SwallowedException")
    public fun migrate(file: Path): List<Diagnostic> {
        val text =
            try {
                file.readText()
            } catch (e: IOException) {
                return failed(file, "cannot read the file: ${e.message}")
            }
        val loaded = YamlLoader.load(file.name, text)
        if (loaded.hasErrors()) return loaded.diagnostics
        val root = loaded.root as? MapNode ?: return failed(file, "the file has no keys")
        val version = versionOf(root) ?: return failed(file, "the file has no whole \"$VERSION_KEY\"")
        val steps = chain(version) ?: return emptyList()
        val migrated =
            try {
                follow(root, steps)
            } catch (e: Failed) {
                return failed(file, e.message.orEmpty())
            }
        val rewritten =
            try {
                TextEditor(text, root, migrated).rewrite()
            } catch (e: RuntimeException) {
                return failed(file, "the file cannot be rewritten: ${e.message}")
            }
        // The last guard of R-CFG-12: a file that does not read back as the migrated tree is not written at all.
        val again = YamlLoader.load(file.name, rewritten)
        if (again.hasErrors() || again.root?.let(::content) != content(migrated)) {
            return failed(file, "the migrated file does not read back")
        }
        return try {
            backup(file).let { copy -> Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING) }
            file.writeText(rewritten)
            emptyList()
        } catch (e: IOException) {
            failed(file, "cannot write the file: ${e.message}")
        }
    }

    /**
     * The tree after every appliable step; [Failed] carries the message of a step that threw. A step is consumer code:
     * anything it throws means this file cannot be migrated (R-CFG-12).
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun follow(
        root: MapNode,
        steps: List<ConfigMigration>,
    ): MapNode {
        var tree = root
        steps.forEach { step ->
            tree =
                try {
                    withVersion(step.transform(tree), step.to)
                } catch (e: RuntimeException) {
                    throw Failed("the migration from ${step.from} to ${step.to} failed: ${e.message}")
                }
        }
        return tree
    }

    /** The steps from [version] to the newest one; null when the file is already there. */
    private fun chain(version: Int): List<ConfigMigration>? {
        val steps = ArrayList<ConfigMigration>()
        var current = version
        while (steps.size <= migrations.size) {
            val step = migrations.firstOrNull { it.from == current } ?: break
            steps += step
            current = step.to
        }
        return steps.takeUnless { it.isEmpty() }
    }

    private fun versionOf(root: MapNode): Int? =
        ((root[VERSION_KEY] as? ScalarNode)?.takeIf { it.type == ScalarType.INT })?.value?.toIntOrNull()

    private fun withVersion(
        tree: MapNode,
        version: Int,
    ): MapNode {
        val entries = LinkedHashMap(tree.entries)
        val old = entries[VERSION_KEY]
        val pos = old?.value?.pos ?: tree.pos
        val key = old?.key ?: ScalarNode(VERSION_KEY, ScalarType.STRING, pos)
        entries[VERSION_KEY] = MapEntry(key, ScalarNode(version.toString(), ScalarType.INT, pos))
        return MapNode(entries, tree.pos)
    }

    /** `.backup/<yyyy-MM-dd_HH-mm>/<file name>` beside [file], created when it is not there yet. */
    private fun backup(file: Path): Path {
        val stamp = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis), clock.zone).format(STAMP)
        val folder = (file.parent ?: Path.of(".")).resolve(BACKUP).resolve(stamp)
        folder.createDirectories()
        return folder.resolve(file.name)
    }

    private fun failed(
        file: Path,
        message: String,
    ): List<Diagnostic> = listOf(Diagnostic(DiagnosticCode.MIGRATION_FAILED, message, SourcePos(file.toString(), 1, 1)))
}

private fun YamlResult.hasErrors() = diagnostics.any { it.severity == Severity.ERROR }

/** A step of the chain that threw; the message becomes `QL-CFG-050`. */
private class Failed(
    message: String,
) : RuntimeException(message)

/** The value of a node without its position, so that a tree can be compared with itself after a rewrite. */
private fun content(node: RawNode?): Any? =
    when (node) {
        null -> null
        is ScalarNode -> node.value.takeUnless { node.type == ScalarType.NULL }
        is ListNode -> node.items.map(::content)
        is MapNode -> node.entries.mapValues { content(it.value.value) }
    }

private val SINGLE_QUOTED = Regex("^'(?:[^']|'')*'")

private val DOUBLE_QUOTED = Regex("""^"(?:[^"\\]|\\.)*"""")

/**
 * The index just after the value at the start of [tail]: after its closing quote when the value is quoted, otherwise
 * where a comment begins. A plain value ends at a '#' that follows a space or a tab; a '#' inside the text is its own.
 */
private fun valueEnd(tail: String): Int =
    listOf(SINGLE_QUOTED, DOUBLE_QUOTED).firstNotNullOfOrNull { it.find(tail) }?.let { it.range.last + 1 }
        ?: ((1 until tail.length).firstOrNull { tail[it] == '#' && tail[it - 1].isWhitespace() } ?: tail.length)

private val PLAIN_TEXT = Regex("[A-Za-z_][A-Za-z0-9_ ./:+\\-]*")

private val NOT_TEXT = setOf("true", "false", "null", "yes", "no", "on", "off")

/**
 * Rewrites the text of a file from [old] to [new] through the positions of its nodes: a changed value is replaced on
 * its line, a removed key loses its lines and a new key is appended to the map it belongs to. Everything else,
 * comments included, stays as written.
 *
 * shortcut: a block scalar and a nested list are replaced as a whole, so comments inside the replaced node go with it;
 * the file is checked against [new] before it is written.
 */
private class TextEditor(
    text: String,
    private val old: MapNode,
    private val new: MapNode,
) {
    private val lines = text.split('\n').toMutableList()
    private val edits = ArrayList<Edit>()

    fun rewrite(): String {
        // The root has no key above it, so its keys start at column 0.
        diff(old, new, parentIndent = -2)
        apply()
        return lines.joinToString("\n")
    }

    /** [parentIndent] is the indentation of the key that owns [before]; a key added under it is indented two more. */
    private fun diff(
        before: MapNode,
        after: MapNode,
        parentIndent: Int,
    ) {
        before.entries.forEach { (name, entry) ->
            if (name !in after.entries) remove(entry)
        }
        after.entries.forEach { (name, entry) ->
            val old = before.entries[name]
            if (old == null) insert(before, entry, parentIndent) else compare(old, entry)
        }
    }

    private fun compare(
        before: MapEntry,
        after: MapEntry,
    ) {
        val old = before.value
        val new = after.value
        if (content(old) == content(new)) return
        if (old is MapNode && new is MapNode) {
            // A flow map on one line has no lines to change inside, so the whole value is replaced.
            if (old.entries.isNotEmpty() && !isFlow(old)) {
                diff(old, new, parentIndent = before.key.pos.column - 1)
                return
            }
        }
        replace(before, new)
    }

    private fun remove(entry: MapEntry) {
        edit(entry.key.pos.line - 1, lastLine(entry.value, lines), emptyList())
    }

    /** Adds one edit, keeping the order it was made in: two edits at one line must not swap. */
    private fun edit(
        start: Int,
        end: Int,
        add: List<String>,
    ) {
        edits += Edit(start, end, add, edits.size)
    }

    private fun insert(
        into: MapNode,
        entry: MapEntry,
        parentIndent: Int,
    ) {
        // An empty map has no key to copy the indentation from, so its keys go two columns under the parent key.
        val indent =
            into.entries.values
                .firstOrNull()
                ?.let { it.key.pos.column - 1 } ?: (parentIndent + 2)
        val at = lastLine(into, lines)
        edit(at, at, renderEntry(entry, indent))
    }

    private fun replaceInline(
        old: ScalarNode,
        value: ScalarNode,
    ) {
        val line = lines[old.pos.line - 1]
        val start = old.pos.column - 1
        val tail = line.substring(start)
        // The run of spaces before the comment is kept, so that a column of a comment does not move.
        var cut = valueEnd(tail)
        while (cut > 0 && tail[cut - 1] == ' ') cut--
        edit(old.pos.line - 1, old.pos.line, listOf(line.take(start) + scalar(value) + tail.substring(cut)))
    }

    private fun replace(
        before: MapEntry,
        value: RawNode,
    ) {
        val old = before.value
        if (old is ScalarNode && value is ScalarNode) return replaceInline(old, value)
        val at = before.key.pos.line - 1
        val pad = before.key.pos.column - 1
        val head = " ".repeat(pad) + scalar(before.key) + ":"
        val replacement =
            if (value is ScalarNode) {
                listOf("$head ${scalar(value)}")
            } else {
                listOf(head) + block(value, pad + 2)
            }
        edit(at, lastLine(old, lines), replacement)
    }

    private fun apply() {
        var lowest = lines.size
        val ordered = compareByDescending<Edit> { it.start }.thenByDescending { it.order }
        edits.sortedWith(ordered).forEach { edit ->
            // An edit inside a region that another edit already rewrote is dropped; the outer one covers it.
            if (edit.end > lowest) return@forEach
            lines.subList(edit.start, edit.end).clear()
            lines.addAll(edit.start, edit.add)
            lowest = edit.start
        }
    }

    private fun isFlow(node: RawNode): Boolean = charAt(node.pos)?.let { it == '{' || it == '[' } == true

    private fun charAt(pos: SourcePos): Char? = lines.getOrNull(pos.line - 1)?.getOrNull(pos.column - 1)
}

private fun lastLine(
    node: RawNode,
    lines: List<String>,
): Int =
    when (node) {
        is ScalarNode -> {
            // A block scalar (`key: |`) goes on under its header, as long as the lines are indented past the key.
            val header = lines.getOrNull(node.pos.line - 1).orEmpty()
            val isBlock = header.getOrNull(node.pos.column - 1).let { it == '|' || it == '>' }
            val indent = header.takeWhile { it == ' ' }.length
            var last = node.pos.line
            if (isBlock) {
                for (number in node.pos.line + 1..lines.size) {
                    val line = lines[number - 1]
                    if (line.isNotBlank() && line.takeWhile { it == ' ' }.length <= indent) break
                    if (line.isNotBlank()) last = number
                }
            }
            last
        }

        is ListNode -> {
            node.items.maxOfOrNull { lastLine(it, lines) }?.coerceAtLeast(node.pos.line) ?: node.pos.line
        }

        is MapNode -> {
            node.entries.values
                .maxOfOrNull { maxOf(it.key.pos.line, lastLine(it.value, lines)) }
                ?.coerceAtLeast(node.pos.line) ?: node.pos.line
        }
    }

/** One key of a map as the line of a block; its value follows on the same line or below it. */
private fun renderEntry(
    entry: MapEntry,
    indent: Int,
): List<String> {
    val head = " ".repeat(indent) + scalar(entry.key) + ":"
    return if (entry.value is ScalarNode) {
        listOf("$head ${scalar(entry.value)}")
    } else {
        listOf(head) + block(entry.value, indent + 2)
    }
}

/** [node] as the lines of a YAML block that starts on its own line, at [indent] spaces. */
private fun block(
    node: RawNode,
    indent: Int,
): List<String> {
    val pad = " ".repeat(indent)
    return when (node) {
        is ScalarNode -> {
            listOf(pad + scalar(node))
        }

        is ListNode -> {
            node.items.flatMap { item ->
                if (item is ScalarNode) {
                    listOf("$pad- ${scalar(item)}")
                } else {
                    val nested = block(item, indent + 2)
                    listOf("$pad- " + nested.first().trimStart()) + nested.drop(1)
                }
            }
        }

        is MapNode -> {
            node.entries.values.flatMap { entry ->
                renderEntry(entry, indent)
            }
        }
    }
}

private data class Edit(
    /** The first line, counting from zero. */
    val start: Int,
    /** The line after the last one, counting from zero. */
    val end: Int,
    val add: List<String>,
    /** The order the edit was made in; two edits at one line keep it. */
    val order: Int,
)

/** [node] as YAML text of one value. */
private fun scalar(node: ScalarNode): String =
    when (node.type) {
        ScalarType.NULL -> "~"
        ScalarType.BOOL, ScalarType.INT, ScalarType.FLOAT -> node.value
        ScalarType.STRING -> if (plain(node.value)) node.value else "'" + node.value.replace("'", "''") + "'"
    }

// A ": " or a colon at the end would end the plain value early, and trailing spaces are not read back.
private fun plain(text: String): Boolean =
    PLAIN_TEXT.matches(text) &&
        text.trimEnd() == text &&
        ": " !in text &&
        !text.endsWith(":") &&
        text.lowercase() !in NOT_TEXT &&
        text.toBigDecimalOrNull() == null
