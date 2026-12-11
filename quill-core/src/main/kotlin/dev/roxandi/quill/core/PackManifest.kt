package dev.roxandi.quill.core

import java.math.BigInteger

private val VERSION = Regex("""\d+(\.\d+)*""")
private val LEADING_VERSION = Regex("""^\d+(\.\d+)*""")
private val COMPARATOR = Regex("""(>=|<=|>|<|=)?(\d+(?:\.\d+)*)""")
private val SPACES = Regex("""\s+""")

// The key of a `requires` map that holds the packs; every other key is a dependency of the consumer.
private const val PACKS = "packs"
private const val ANY = "*"

private const val ID = "id of a pack must be text"
private const val PRIORITY = "priority of a pack must be a whole number"
private const val VERSION_TEXT = "version of a pack must be a dotted version such as 1.2.0"
private const val AUTHORS = "authors of a pack must be a list of names"
private const val REQUIRES = "requires of a pack must be a list of pack ids or a map of requirements"
private const val PACK_RANGES = "requires.packs must be a map of pack ids to version ranges"
private const val HINT = "write pack.yml as a mapping with id, priority, version, authors and requires"
private val PACK_ID = Regex("[a-z0-9_.-]+")

/** A dotted version such as `1.2.0`, compared part by part as numbers; a missing part is 0. */
internal class Version private constructor(
    private val parts: List<BigInteger>,
) : Comparable<Version> {
    override fun compareTo(other: Version): Int =
        (0 until maxOf(parts.size, other.parts.size))
            .map { part(it).compareTo(other.part(it)) }
            .firstOrNull { it != 0 } ?: 0

    private fun part(index: Int) = parts.getOrElse(index) { BigInteger.ZERO }

    companion object {
        /** [text] if it is a dotted version and nothing else; null otherwise. */
        fun parse(text: String): Version? =
            text.takeIf(VERSION::matches)?.let { Version(it.split('.').map(::BigInteger)) }

        /** The dotted version [text] starts with, so a consumer's `2.1.0-SNAPSHOT` is `2.1.0`; null without one. */
        fun leading(text: String): Version? = LEADING_VERSION.find(text)?.let { parse(it.value) }
    }
}

/** `*`, or comparators such as `>=1.0 <2` separated by spaces that must all hold (R-CFG-03). */
internal class VersionRange private constructor(
    private val checks: List<(Version) -> Boolean>,
) {
    /** Whether [version] is in the range; an unknown version is only in `*`. */
    fun accepts(version: Version?): Boolean = checks.isEmpty() || (version != null && checks.all { it(version) })

    companion object {
        /** The range [text] describes; null when it is not a range. */
        fun parse(text: String): VersionRange? {
            val tokens = text.trim().split(SPACES)
            val matches = tokens.map(COMPARATOR::matchEntire)
            return when {
                tokens == listOf(ANY) -> VersionRange(emptyList())
                null in matches -> null
                else -> VersionRange(matches.filterNotNull().map(::check))
            }
        }

        private fun check(match: MatchResult): (Version) -> Boolean {
            val bound = checkNotNull(Version.parse(match.groupValues[2]))
            return when (match.groupValues[1]) {
                ">=" -> { version -> version >= bound }
                ">" -> { version -> version > bound }
                "<=" -> { version -> version <= bound }
                "<" -> { version -> version < bound }
                else -> { version -> version.compareTo(bound) == 0 }
            }
        }
    }
}

/** One entry of `requires`: a pack, or a dependency the consumer describes, with the [range] of versions it takes. */
internal class Requirement(
    val name: String,
    val pack: Boolean,
    val range: String,
    val pos: SourcePos,
) {
    private val accepted = checkNotNull(VersionRange.parse(range))

    /**
     * Why the requirement does not hold for the [version] of what is [available], in words that follow "the content
     * pack x requires"; null when it holds.
     */
    fun unmet(
        available: Boolean,
        version: String?,
    ): String? {
        val what = if (pack) "the pack \"$name\"" else "\"$name\""
        return when {
            !available && pack -> "$what, which is not loaded"
            !available -> "$what, which is not available"
            accepted.accepts(version?.let(Version::leading)) -> null
            version == null -> "$what $range, which has no version"
            else -> "$what $range, but its version is $version"
        }
    }
}

/** What a `pack.yml` describes, with its requirements and the place a duplicate id is reported at. */
internal class PackManifest(
    val info: PackInfo,
    val requirements: List<Requirement>,
    val pos: SourcePos,
)

private class BadManifest(
    override val message: String,
    val pos: SourcePos,
) : RuntimeException(message)

/** The pack [root] of the `pack.yml` at [path] describes (R-CFG-02); null after `QL-CFG-041` when it is bad. */
internal fun readManifest(
    root: RawNode?,
    folder: String,
    path: String,
    sink: DiagnosticSink,
): PackManifest? =
    try {
        manifestOf(root, folder, path)
    } catch (e: BadManifest) {
        sink.report(Diagnostic(DiagnosticCode.PACK_INVALID, e.message, e.pos, HINT))
        null
    }

private fun manifestOf(
    root: RawNode?,
    folder: String,
    path: String,
): PackManifest {
    // An empty pack.yml is a pack with the defaults of R-CFG-02.
    if (root == null) {
        checkId(folder, SourcePos(path, 1, 1))
        return PackManifest(PackInfo(folder), emptyList(), SourcePos(path, 1, 1))
    }
    if (root !is MapNode) bad("pack.yml must be a mapping of id, priority and requires", root)
    val id = root["id"]?.let { text(it, ID) } ?: folder
    checkId(id, root["id"]?.pos ?: root.pos)
    val priority = root["priority"]?.let { text(it, PRIORITY).toIntOrNull() ?: bad(PRIORITY, it) } ?: 0
    val version = root["version"]?.let { text(it, VERSION_TEXT).takeIf(VERSION::matches) ?: bad(VERSION_TEXT, it) }
    val authors =
        root["authors"]?.let {
            (it as? ListNode ?: bad(AUTHORS, it)).items.map { name ->
                text(name, AUTHORS)
            }
        }
    val requirements = root["requires"]?.let(::requirements).orEmpty()
    val info = PackInfo(id, priority, requirements.filter { it.pack }.map { it.name }, version, authors.orEmpty(), root)
    return PackManifest(info, requirements, (root.entries["requires"]?.key ?: root).pos)
}

private fun requirements(node: RawNode): List<Requirement> =
    when (node) {
        is ListNode -> {
            node.items.map { Requirement(text(it, REQUIRES), pack = true, ANY, it.pos) }
        }

        is MapNode -> {
            node.entries.values.flatMap { entry ->
                if (entry.key.value == PACKS) {
                    val packs = entry.value as? MapNode ?: bad(PACK_RANGES, entry.value)
                    packs.entries.values.map { requirement(it, pack = true) }
                } else {
                    listOf(requirement(entry, pack = false))
                }
            }
        }

        else -> {
            bad(REQUIRES, node)
        }
    }

private fun requirement(
    entry: MapEntry,
    pack: Boolean,
): Requirement {
    val range = text(entry.value, """a requirement takes a version range such as ">=1.0" or "*"""")
    if (VersionRange.parse(range) == null) bad("not a version range: $range", entry.value)
    return Requirement(entry.key.value, pack, range, entry.key.pos)
}

private fun text(
    node: RawNode,
    message: String,
): String = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value ?: bad(message, node)

private fun bad(
    message: String,
    node: RawNode,
): Nothing = throw BadManifest(message, node.pos)

// A pack id is a prefix of file ids (`winter:frost`), so it must not hold the separator or a space.
private fun checkId(
    id: String,
    pos: SourcePos,
) {
    if (!PACK_ID.matches(id)) throw BadManifest("the id \"$id\" of a pack must use only a-z, 0-9, _, . and -", pos)
}
