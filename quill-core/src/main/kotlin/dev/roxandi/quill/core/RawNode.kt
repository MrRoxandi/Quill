package dev.roxandi.quill.core

/** A place in a config file. Line and column start at 1; the column counts characters. */
public data class SourcePos(
    public val file: String,
    public val line: Int,
    public val column: Int,
) {
    override fun toString(): String = "$file:$line:$column"
}

/** A parsed YAML value. An alias is the very node of its anchor, so it keeps the position of the anchor. */
public sealed interface RawNode {
    /** Where the node starts in its file. */
    public val pos: SourcePos
}

/** The type of a scalar by the YAML 1.2 core schema; quoted and block scalars are strings. */
public enum class ScalarType {
    NULL,
    BOOL,
    INT,
    FLOAT,
    STRING,
}

/** A scalar with its text as written. */
public data class ScalarNode(
    public val value: String,
    public val type: ScalarType,
    override val pos: SourcePos,
) : RawNode

/** A sequence in the order of the file. */
public data class ListNode(
    public val items: List<RawNode>,
    override val pos: SourcePos,
) : RawNode

/** A key and its value, each with its own position. */
public data class MapEntry(
    public val key: ScalarNode,
    public val value: RawNode,
)

/** A mapping whose [entries] keep the order of the file. */
public data class MapNode(
    public val entries: Map<String, MapEntry>,
    override val pos: SourcePos,
) : RawNode {
    /** The value of [key], or null when the mapping has no such key. */
    public operator fun get(key: String): RawNode? = entries[key]?.value
}
