package dev.roxandi.quill.core

import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.CollectionStartEvent
import org.snakeyaml.engine.v2.events.Event
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.events.ScalarEvent
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.scanner.StreamReader
import org.snakeyaml.engine.v2.schema.CoreSchema
import kotlin.jvm.optionals.getOrNull

// Limits against hostile or broken files; real configs are far below them.
private const val MAX_DEPTH = 64
private const val MAX_NODES = 100_000
private const val TAG_HINT = """quote the value if "!" is part of the text"""

/** What a file gave (R-CFG-01): [root] is null when the file is empty or unreadable; [diagnostics] tells which. */
public data class YamlResult(
    public val root: RawNode?,
    public val diagnostics: List<Diagnostic>,
)

/** Reads one YAML 1.2 document into a tree with positions (R-CFG-01). Bad input never throws. */
public object YamlLoader {
    // Any failure of the library must become a diagnostic: it also throws plain runtime exceptions on bad escapes.
    @Suppress("TooGenericExceptionCaught")
    public fun load(
        file: String,
        text: String,
    ): YamlResult {
        val source = text.removePrefix("\uFEFF")
        val settings = LoadSettings.builder().setLabel(file).build()
        forbiddenCharacter(file, source)?.let { return it }
        var builder: TreeBuilder? = null
        return try {
            builder = TreeBuilder(file, Parse(settings).parseString(source).iterator())
            YamlResult(builder.document(), emptyList())
        } catch (e: Rejected) {
            failure(e.pos, e.message, e.hint)
        } catch (e: MarkedYamlEngineException) {
            val pos = position(file, e.problemMark.getOrNull())
            val line = source.lineSequence().elementAtOrNull(pos.line - 1).orEmpty()
            val hint = "quote the value if it contains braces or \": \"".takeIf { '{' in line }
            failure(pos, e.problem, hint)
        } catch (e: RuntimeException) {
            failure(builder?.last ?: SourcePos(file, 1, 1), e.message ?: "cannot read the file")
        }
    }

    // Checked here because the position in the library exception is relative to its read buffer.
    private fun forbiddenCharacter(
        file: String,
        source: String,
    ): YamlResult? {
        var line = 1
        var column = 1
        for (code in source.codePoints().iterator()) {
            if (!StreamReader.isPrintable(code)) {
                return failure(SourcePos(file, line, column), "character U+%04X is not allowed".format(code))
            }
            if (code == '\n'.code) {
                line++
                column = 1
            } else {
                column++
            }
        }
        return null
    }

    private fun failure(
        pos: SourcePos,
        message: String,
        hint: String? = null,
    ) = YamlResult(null, listOf(Diagnostic(DiagnosticCode.YAML_SYNTAX, message, pos, hint)))
}

private class Rejected(
    val pos: SourcePos,
    override val message: String,
    val hint: String? = null,
) : RuntimeException()

private fun position(
    file: String,
    mark: Mark?,
) = SourcePos(file, (mark?.line ?: 0) + 1, (mark?.column ?: 0) + 1)

/** A node with its size and height as if every alias in it were written out. */
private class Built(
    val node: RawNode,
    val size: Int,
    val height: Int,
)

// Builds from parser events, not with the library composer: the composer recurses without a depth limit.
private class TreeBuilder(
    private val file: String,
    private val events: Iterator<Event>,
) {
    private val anchors = HashMap<String, Built>()
    private val resolver = CoreSchema().scalarResolver

    var last = SourcePos(file, 1, 1)
        private set

    fun document(): RawNode? {
        next() // stream start
        if (next().eventId == Event.ID.StreamEnd) return null
        val root = node(next(), 1).node
        next() // document end
        val after = next()
        if (after.eventId != Event.ID.StreamEnd) reject(pos(after), "only one document per file is allowed")
        return root
    }

    private fun next(): Event = events.next().also { last = pos(it) }

    private fun pos(event: Event) = position(file, event.startMark.getOrNull())

    private fun reject(
        pos: SourcePos,
        message: String,
        hint: String? = null,
    ): Nothing = throw Rejected(pos, message, hint)

    private fun node(
        event: Event,
        depth: Int,
    ): Built {
        val pos = pos(event)
        // Before recursing: this is what keeps the stack shallow.
        if (depth > MAX_DEPTH) rejectDepth(pos)
        if (event is AliasEvent) {
            val name = event.alias.value
            return anchors[name] ?: reject(pos, "alias *$name has no complete anchor before it")
        }
        val anchor = (event as NodeEvent).anchor.getOrNull()?.value
        // Not usable inside itself: that would be a recursive structure.
        if (anchor != null) anchors.remove(anchor)
        val built =
            when {
                event is ScalarEvent -> scalar(event, pos)
                event.eventId == Event.ID.SequenceStart -> list(event as CollectionStartEvent, pos, depth)
                else -> map(event as CollectionStartEvent, pos, depth)
            }
        // A chain of aliases can be deep although each part of it is shallow.
        if (built.height > MAX_DEPTH) rejectDepth(pos)
        if (anchor != null) anchors[anchor] = built
        return built
    }

    private fun rejectDepth(pos: SourcePos): Nothing = reject(pos, "nested deeper than $MAX_DEPTH levels")

    private fun rejectTag(
        tag: String?,
        pos: SourcePos,
    ) {
        // Explicit tags are not part of the config format.
        if (tag != null) reject(pos, "YAML tags are not supported: $tag", TAG_HINT)
    }

    private fun scalar(
        event: ScalarEvent,
        pos: SourcePos,
    ): Built {
        rejectTag(event.tag.getOrNull(), pos)
        val type =
            if (!event.isPlain) {
                ScalarType.STRING
            } else {
                when (resolver.resolve(event.value, true)) {
                    Tag.NULL -> ScalarType.NULL
                    Tag.BOOL -> ScalarType.BOOL
                    Tag.INT -> ScalarType.INT
                    Tag.FLOAT -> ScalarType.FLOAT
                    else -> ScalarType.STRING
                }
            }
        return Built(ScalarNode(event.value, type, pos), 1, 1)
    }

    private fun list(
        start: CollectionStartEvent,
        pos: SourcePos,
        depth: Int,
    ): Built {
        rejectTag(start.tag.getOrNull(), pos)
        val items = ArrayList<RawNode>()
        var size = 1
        var height = 1
        var event = next()
        while (event.eventId != Event.ID.SequenceEnd) {
            val item = node(event, depth + 1)
            items += item.node
            size = grow(size, item, pos)
            height = maxOf(height, item.height + 1)
            event = next()
        }
        return Built(ListNode(items, pos), size, height)
    }

    private fun map(
        start: CollectionStartEvent,
        pos: SourcePos,
        depth: Int,
    ): Built {
        rejectTag(start.tag.getOrNull(), pos)
        val entries = LinkedHashMap<String, MapEntry>()
        var size = 1
        var height = 1
        var event = next()
        while (event.eventId != Event.ID.MappingEnd) {
            // An alias used as a key keeps the position of its anchor, so errors use the position of the event.
            val keyPos = pos(event)
            val key = node(event, depth + 1).node as? ScalarNode ?: reject(keyPos, "a key must be a single value")
            if (key.value in entries) reject(keyPos, "duplicate key \"${key.value}\"")
            val value = node(next(), depth + 1)
            entries[key.value] = MapEntry(key, value.node)
            size = grow(size, value, pos)
            height = maxOf(height, value.height + 1)
            event = next()
        }
        return Built(MapNode(entries, pos), size, height)
    }

    // Checked on every child, so the sum cannot overflow.
    private fun grow(
        size: Int,
        child: Built,
        pos: SourcePos,
    ): Int {
        val grown = size + child.size
        if (grown > MAX_NODES) reject(pos, "more than $MAX_NODES nodes, counting aliases")
        return grown
    }
}
