package dev.roxandi.quill.core

import java.io.IOException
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
 * A kind of content file: the [dir] folder of the root and of every pack is read into the category [name], and its
 * layers are merged by [rules].
 */
public data class Category(
    public val name: String,
    public val dir: String,
    public val rules: MergeRules = MergeRules(),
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

/** The `pack.yml` of a content pack: its [id], its [priority] for patches and the packs it [requires]. */
public data class PackInfo(
    public val id: String,
    public val priority: Int = 0,
    public val requires: List<String> = emptyList(),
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
 * pack that is not loaded is left out and reported as `QL-CFG-040`.
 */
public class ContentSource(
    public val root: Path,
    public val categories: List<Category>,
    public val sink: DiagnosticSink = DiagnosticSink(),
    public val packsDir: String = "packs",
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
        val info: PackInfo,
        val requiresPos: SourcePos,
    )

    private fun readPacks(): List<FoundPack> {
        val dir = root.resolve(packsDir)
        if (!dir.isDirectory()) return emptyList()
        val packs =
            Files.list(dir).use { paths ->
                paths
                    .filter { it.isDirectory() }
                    .toList()
                    .sorted()
                    .mapNotNull(::readPack)
            }
        // Keeps the first pack of every id; a later pack with the same id is not loaded (QL-CFG-041).
        val ids = HashSet<String>()
        return packs.filter { pack ->
            ids.add(pack.info.id).also { fresh ->
                if (!fresh) {
                    val message = "the pack id \"${pack.info.id}\" is already used by another pack"
                    sink.report(Diagnostic(DiagnosticCode.PACK_INVALID, message, pack.requiresPos, DUPLICATE_HINT))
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
        return if (broken) {
            null
        } else {
            packOf(result.root, dir.name, path)?.let { (info, pos) -> FoundPack(dir, info, pos) }
        }
    }

    /** The pack described by [root], with the place a missing requirement is reported at; null when it is invalid. */
    private fun packOf(
        root: RawNode?,
        folder: String,
        path: String,
    ): Pair<PackInfo, SourcePos>? =
        when (root) {
            // An empty pack.yml is a pack with the defaults of R-CFG-02.
            null -> PackInfo(folder) to SourcePos(path, 1, 1)

            is MapNode -> packInfo(root, folder, path)?.let { it to (root.entries["requires"]?.key ?: root).pos }

            else -> invalid(path, "pack.yml must be a mapping of id, priority and requires", root)
        }

    private fun packInfo(
        map: MapNode,
        folder: String,
        path: String,
    ): PackInfo? {
        val idNode = map["id"]
        val priorityNode = map["priority"]
        val requiresNode = map["requires"]
        val problem =
            when {
                idNode != null && idNode !is ScalarNode -> {
                    "id of a pack must be text" to idNode
                }

                priorityNode != null && (priorityNode as? ScalarNode)?.value?.toIntOrNull() == null -> {
                    "priority of a pack must be a whole number" to priorityNode
                }

                requiresNode != null && (requiresNode !is ListNode || requiresNode.items.any { it !is ScalarNode }) -> {
                    "requires of a pack must be a list of pack ids" to requiresNode
                }

                else -> {
                    null
                }
            }
        return if (problem != null) {
            invalid(path, problem.first, problem.second)
        } else {
            PackInfo(
                id = (idNode as? ScalarNode)?.value ?: folder,
                priority = (priorityNode as? ScalarNode)?.value?.toIntOrNull() ?: 0,
                requires = (requiresNode as? ListNode)?.items.orEmpty().mapNotNull { (it as? ScalarNode)?.value },
            )
        }
    }

    private fun <T> invalid(
        path: String,
        message: String,
        node: RawNode,
    ): T? {
        sink.report(Diagnostic(DiagnosticCode.PACK_INVALID, message, node.pos, PACK_INVALID_HINT))
        return null
    }

    private fun selectPacks(): List<PackInfo> {
        val loaded = HashSet<String>()
        var changed = true
        // A chain of requirements is satisfied whatever the order of the folders; a cycle never is.
        while (changed) {
            changed = false
            for (pack in found) {
                if (pack.info.id !in loaded && pack.info.requires.all { it in loaded }) {
                    loaded += pack.info.id
                    changed = true
                }
            }
        }
        found
            .filter { it.info.id !in loaded }
            .forEach { reportMissing(it, loaded) }
        return found
            .map { it.info }
            .filter { it.id in loaded }
            .sortedWith(compareBy({ it.priority }, { it.id }))
    }

    private fun reportMissing(
        pack: FoundPack,
        loaded: Set<String>,
    ) {
        val missing =
            pack.info.requires
                .filter { it !in loaded }
                .joinToString(" and ") { "\"$it\"" }
        val message = "the content pack \"${pack.info.id}\" requires $missing, which is not loaded"
        sink.report(Diagnostic(DiagnosticCode.PACK_REQUIRES, message, pack.requiresPos, REQUIRES_HINT))
    }

    private fun readFiles(): List<ContentFile> {
        val rootFiles = categories.flatMap { category -> readCategory(category, root, null) }
        val packFiles =
            found
                .filter { pack -> packs.any { it.id == pack.info.id } }
                .flatMap { pack -> categories.flatMap { readCategory(it, pack.dir, pack.info.id) } }
        return rootFiles + packFiles
    }

    private fun readCategory(
        category: Category,
        base: Path,
        pack: String?,
    ): List<ContentFile> {
        val dir = base.resolve(category.dir)
        if (!dir.isDirectory()) return emptyList()
        val prefix = if (pack == null) "" else "$packsDir/${base.name}/"
        return Files.walk(dir).use { paths ->
            paths
                .filter { it.isRegularFile() && it.extension.lowercase() in YAML_EXTENSIONS }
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

    private fun readFile(
        category: Category,
        pack: String?,
        text: String,
        path: String,
        local: String,
    ): ContentFile? {
        val result = YamlLoader.load(path, text)
        sink.report(result.diagnostics)
        val id = if (pack == null) local else "$pack:$local"
        val written = (result.root as? MapNode)?.get("id") as? ScalarNode
        if (written != null && written.value != local && written.value != id) {
            sink.report(Diagnostic(DiagnosticCode.ID_MISMATCH, "id must match the file path: $local", written.pos))
            return null
        }
        return ContentFile(category.name, id, pack, path, text, result.root)
    }

    private companion object {
        const val REQUIRES_HINT = "install the required content packs or remove them from requires"
        const val PACK_INVALID_HINT = "write pack.yml as a mapping with id, priority and a list of requires"
        const val DUPLICATE_HINT = "give every pack its own id in pack.yml, or remove one of the pack folders"
    }
}
