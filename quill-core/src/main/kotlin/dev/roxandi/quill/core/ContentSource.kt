package dev.roxandi.quill.core

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

private val YAML_EXTENSIONS = setOf("yml", "yaml")
private const val PACK_FILE = "pack.yml"

/** The text of [file], or null after reporting QL-CFG-001 at [path] when the file cannot be read. */
internal fun readOrReport(
    file: Path,
    path: String,
    sink: DiagnosticSink,
): String? =
    try {
        file.readText()
    } catch (e: IOException) {
        sink.report(Diagnostic(DiagnosticCode.YAML_SYNTAX, "cannot read the file: ${e.message}", SourcePos(path, 1, 1)))
        null
    }

/**
 * The entries [read] lists from the folder at [path], or none after reporting QL-CFG-001 at [path] when the folder
 * cannot be listed (a permission, or a folder deleted during the walk).
 */
internal fun <T> listOrReport(
    path: String,
    sink: DiagnosticSink,
    read: () -> List<T>,
): List<T> {
    fun report(e: Exception): List<T> {
        sink.report(
            Diagnostic(DiagnosticCode.YAML_SYNTAX, "cannot read the folder: ${e.message}", SourcePos(path, 1, 1)),
        )
        return emptyList()
    }
    return try {
        read()
    } catch (e: IOException) {
        report(e)
    } catch (e: UncheckedIOException) {
        report(e)
    }
}

/** Whether a segment of this relative path starts with a dot, such as the `.backup` folder of a migration. */
internal fun Path.hasHiddenSegment(): Boolean = any { it.name.startsWith(".") }

/**
 * A kind of content file: the [dir] folder of the root and of every pack is read into the category [name], and its
 * layers are merged by [rules].
 *
 * With [namespacedIds] a file of the root (not of a pack) may write `id: namespace:path`, where `path` is its own id
 * from the path and `namespace` is lower case text of `a-z`, `0-9`, `_`, `.`, `-`; the file then has that id.
 */
public data class Category(
    public val name: String,
    public val dir: String,
    public val rules: MergeRules = MergeRules(),
    public val namespacedIds: Boolean = false,
)

/**
 * How the layers of one category merge beyond R-CFG-07; the defaults change nothing.
 *
 * Keys in [accumulate] collect their lists from every layer instead of replacing them (R-CFG-14). With [pathOps] the
 * top-level keys `override`, `add` and `remove` of a layer change the tree by paths (R-CFG-15); a path segment not
 * found in a map is looked up in the maps under its [pathContainers] keys, in their order.
 */
public data class MergeRules(
    public val accumulate: Set<String> = emptySet(),
    public val pathOps: Boolean = false,
    public val pathContainers: Set<String> = emptySet(),
)

/** The `pack.yml` of a content pack (R-CFG-02). */
public data class PackInfo(
    /** The id of the pack: its `id`, or the name of its folder. */
    public val id: String,
    /** The `priority` of its patches (R-CFG-09). */
    public val priority: Int = 0,
    /** The ids of the packs it requires, from the list form of `requires` or from `requires.packs`. */
    public val requires: List<String> = emptyList(),
    /** Its dotted `version`, such as `1.2.0`; null when it has none. */
    public val version: String? = null,
    /** Its `authors`, as written. */
    public val authors: List<String> = emptyList(),
    /** The whole `pack.yml`, so the consumer can read keys of its own, such as `assets`; null when it is empty. */
    public val root: MapNode? = null,
)

/** One YAML file of a category, with the tree it parsed into and where it came from. */
public data class ContentFile(
    /** The [Category.name] of the folder the file was found in. */
    public val category: String,
    /** The id of the file (R-CFG-02): `templates/sky_crate`, or `winter:frost` for a file of the pack `winter`. */
    public val id: String,
    /** The id of the pack the file belongs to; null for a file of the content root. */
    public val pack: String?,
    /** The path from the content root, as diagnostics show it: `drops/templates/sky_crate.yml`. */
    public val path: String,
    /** The text as written, which a migration rewrites while keeping comments (R-CFG-12). */
    public val text: String,
    /** The parsed file; null when it is empty or when its YAML is broken. */
    public val root: RawNode?,
)

/**
 * The files of a content root and of its packs (R-CFG-02, R-CFG-03). The tree is read once, into [files] and [packs];
 * a file that appears later is seen by a new instance. Problems go to [sink].
 *
 * Packs live in `<root>/<packsDir>/<folder>` and are described by their `pack.yml`. A pack whose `requires` names a
 * pack that is not loaded, or a dependency that is not among [dependencies], or either of them in a version out of
 * the range, is left out and reported as `QL-CFG-040`.
 *
 * [dependencies] are what the consumer has besides the packs, by name, with their versions; a null version means the
 * dependency is there and its version is unknown, which only the range `*` accepts.
 */
public class ContentSource(
    public val root: Path,
    public val categories: List<Category>,
    public val sink: DiagnosticSink = DiagnosticSink(),
    public val packsDir: String = "packs",
    public val dependencies: Map<String, String?> = emptyMap(),
) {
    private val found: List<FoundPack> = readPacks()

    /** The packs that are loaded, in the order of R-CFG-09: by `priority`, then by id. */
    public val packs: List<PackInfo> = selectPacks()

    /** Every file of every category: the root first, then the files of [packs] in their order. */
    public val files: List<ContentFile> = readFiles()

    private val byId: Map<Pair<String, String>, ContentFile> by lazy { files.associateBy { it.category to it.id } }

    /**
     * The file of [category] with [id]. An id without a prefix is looked up in [pack] first and then in the root
     * (R-CFG-03); a prefixed one, such as `winter:frost`, only in the pack it names.
     */
    public fun find(
        category: String,
        id: String,
        pack: String? = null,
    ): ContentFile? {
        if (':' in id) return byId[category to id]
        val own = pack?.let { byId[category to "$it:$id"] }
        return own ?: byId[category to id]
    }

    /** The folder of every loaded pack by its id; the `patches/` of a pack are read from there (R-CFG-09). */
    public val packFolders: Map<String, Path> =
        found.filter { pack -> packs.any { it.id == pack.info.id } }.associate { it.info.id to it.dir }

    private class FoundPack(
        val dir: Path,
        val manifest: PackManifest,
    ) {
        val info: PackInfo get() = manifest.info
    }

    private fun readPacks(): List<FoundPack> {
        val dir = root.resolve(packsDir)
        if (!dir.isDirectory()) return emptyList()
        val packs =
            listOrReport(packsDir, sink) {
                Files.list(dir).use { paths ->
                    paths
                        .filter { it.isDirectory() }
                        .toList()
                        .sorted()
                        .mapNotNull(::readPack)
                }
            }
        // Keeps the first pack of every id; a later pack with the same id is not loaded (QL-CFG-041).
        val ids = HashSet<String>()
        return packs.filter { pack ->
            ids.add(pack.info.id).also { fresh ->
                if (!fresh) {
                    val message = "the pack id \"${pack.info.id}\" is already used by another pack"
                    sink.report(Diagnostic(DiagnosticCode.PACK_INVALID, message, pack.manifest.pos, DUPLICATE_HINT))
                }
            }
        }
    }

    private fun readPack(dir: Path): FoundPack? {
        val file = dir.resolve(PACK_FILE)
        val path = "$packsDir/${dir.name}/$PACK_FILE"
        val text = file.takeIf { it.isRegularFile() }?.let { readOrReport(it, path, sink) } ?: return null
        val result = YamlLoader.load(path, text)
        sink.report(result.diagnostics)
        val broken = result.diagnostics.any { it.severity == Severity.ERROR }
        return if (broken) null else readManifest(result.root, dir.name, path, sink)?.let { FoundPack(dir, it) }
    }

    private fun selectPacks(): List<PackInfo> {
        val loaded = HashSet<String>()
        var changed = true
        // A chain of requirements is satisfied whatever the order of the folders; a cycle never is.
        while (changed) {
            changed = false
            for (pack in found) {
                if (pack.info.id !in loaded && pack.manifest.requirements.all { unmet(it, loaded) == null }) {
                    loaded += pack.info.id
                    changed = true
                }
            }
        }
        for (pack in found.filter { it.info.id !in loaded }) {
            for (requirement in pack.manifest.requirements) {
                val reason = unmet(requirement, loaded) ?: continue
                val message = "the content pack \"${pack.info.id}\" requires $reason"
                sink.report(Diagnostic(DiagnosticCode.PACK_REQUIRES, message, requirement.pos, REQUIRES_HINT))
            }
        }
        return found
            .map { it.info }
            .filter { it.id in loaded }
            .sortedWith(compareBy({ it.priority }, { it.id }))
    }

    private fun unmet(
        requirement: Requirement,
        loaded: Set<String>,
    ): String? =
        if (requirement.pack) {
            val version = found.firstOrNull { it.info.id == requirement.name }?.info?.version
            requirement.unmet(requirement.name in loaded, version)
        } else {
            requirement.unmet(requirement.name in dependencies, dependencies[requirement.name])
        }

    private fun readFiles(): List<ContentFile> {
        val rootFiles = categories.flatMap { category -> readCategory(category, root, null) }
        val packFiles =
            packs
                .mapNotNull { info -> found.firstOrNull { it.info.id == info.id } }
                .flatMap { pack -> categories.flatMap { readCategory(it, pack.dir, pack.info.id) } }
        // Two files of one category with one id would resolve differently in every lookup: the later one is skipped.
        val seen = HashMap<Pair<String, String>, String>()
        return (rootFiles + packFiles).filter { file ->
            val earlier = seen.putIfAbsent(file.category to file.id, file.path)
            if (earlier != null) {
                val message = "the id ${file.id} of ${file.category} is already used by $earlier"
                sink.report(Diagnostic(DiagnosticCode.DUPLICATE_ID, message, SourcePos(file.path, 1, 1)))
            }
            earlier == null
        }
    }

    private fun readCategory(
        category: Category,
        base: Path,
        pack: String?,
    ): List<ContentFile> {
        val dir = base.resolve(category.dir)
        if (!dir.isDirectory()) return emptyList()
        val prefix = if (pack == null) "" else "$packsDir/${base.name}/"
        return listOrReport(prefix + category.dir, sink) {
            Files.walk(dir).use { paths ->
                paths
                    .filter { it.isRegularFile() && it.extension.lowercase() in YAML_EXTENSIONS }
                    .filter { !dir.relativize(it).hasHiddenSegment() }
                    .toList()
                    .sorted()
                    .mapNotNull { file ->
                        val relative = dir.relativize(file).invariantSeparatorsPathString
                        val path = prefix + category.dir + "/" + relative
                        val text = readOrReport(file, path, sink) ?: return@mapNotNull null
                        readFile(category, pack, text, path, relative.removeSuffix("." + file.extension))
                    }
            }
        }
    }

    private fun readFile(
        category: Category,
        pack: String?,
        text: String,
        path: String,
        local: String,
    ): ContentFile? {
        val result = YamlLoader.load(path, text)
        sink.report(result.diagnostics)
        var id = if (pack == null) local else "$pack:$local"
        val written = (result.root as? MapNode)?.get("id")
        // An id that is not text, such as a list, matches no path.
        val writtenText = (written as? ScalarNode)?.value
        if (writtenText != null && category.namespacedIds && isNamespaced(writtenText, local, pack)) id = writtenText
        if (written != null && writtenText != local && writtenText != id) {
            sink.report(Diagnostic(DiagnosticCode.ID_MISMATCH, "id must match the file path: $local", written.pos))
            return null
        }
        return ContentFile(category.name, id, pack, path, text, result.root)
    }

    private fun isNamespaced(
        written: String,
        local: String,
        pack: String?,
    ): Boolean =
        pack == null && written.substringAfter(':', "") == local && NAMESPACE.matches(written.substringBefore(':'))

    private companion object {
        val NAMESPACE = Regex("[a-z0-9_.-]+")
        const val REQUIRES_HINT = "install what the pack requires in a version in its range, or remove it from requires"
        const val DUPLICATE_HINT = "give every pack its own id in pack.yml, or remove one of the pack folders"
    }
}
