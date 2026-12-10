package dev.roxandi.quill.core

private val PATCH_EXTENSIONS = listOf(".yml", ".yaml")
private val SEGMENT = Regex("[a-z0-9_.-]+")

// A patch changes values; what the file is and what it extends stays.
private val FORBIDDEN = listOf("id", "extends", "abstract")

/** One file of `packs/<pack>/patches/`: its [path] below that folder, the [root] it parsed into. */
public data class PackPatch(
    /** The id of the pack the patch belongs to. */
    public val pack: String,
    /** The `priority` of that pack: a patch of a pack with a higher priority wins. */
    public val priority: Int,
    /** The path below `packs/<pack>/patches/`, such as `things/box.yml` (R-CFG-09). */
    public val path: String,
    /** The parsed patch. */
    public val root: MapNode,
)

/**
 * The patches of the content packs (R-CFG-09). A patch is a layer right after the file it patches, so a patched
 * template changes its children and the file itself still wins over its templates. Patches of one file come in the
 * order of pack `priority`, on a tie — by pack id.
 *
 * A [PackPatch.path] names a file of the content root as `<category>/<file id>.yml`, such as `things/box.yml`, and a
 * file of a pack as `<pack>/<category>/<file id>.yml`, such as `winter/things/frost.yml`; the first segment is a pack
 * only when [packs] has it, so a category never shadows a pack that is installed.
 */
public class PatchApplier(
    patches: List<PackPatch>,
    private val sink: DiagnosticSink,
    packs: Set<String> = emptySet(),
) {
    private val targeted: List<Pair<Pair<String, String>, PackPatch>> =
        patches
            .sortedWith(compareBy(PackPatch::priority, PackPatch::pack))
            .mapNotNull { patch -> target(patch, packs)?.let { it to patch } }

    private val byTarget: Map<Pair<String, String>, List<MapNode>> =
        targeted.groupBy({ it.first }, { allowed(it.second.root) })

    /** [layer] of the file [id] of [category], followed by the patches of that file. */
    public fun apply(
        category: String,
        id: String,
        layer: MapNode,
    ): List<MapNode> = listOf(layer) + byTarget[category to id].orEmpty()

    /**
     * Reports every patch whose target is none of [files] (`category` to file id), as `QL-CFG-042` (R-CFG-09). Call it
     * once, after every file was compiled: only then is it known that a patch never applied.
     */
    public fun reportUnmatched(files: Set<Pair<String, String>>) {
        targeted
            .filter { it.first !in files }
            .forEach { (_, patch) ->
                val message = "the patch matches no file: ${patch.path}"
                sink.report(Diagnostic(DiagnosticCode.PATCH_UNMATCHED, message, patch.root.pos, UNMATCHED_HINT))
            }
    }

    private fun target(
        patch: PackPatch,
        packs: Set<String>,
    ): Pair<String, String>? {
        val extension = PATCH_EXTENSIONS.firstOrNull(patch.path::endsWith)
        val parts = extension?.let { patch.path.dropLast(it.length).split('/') }.orEmpty()
        if (parts.size < 2 || !parts.all(::isName)) return wrong(patch, BAD_PATH)
        val pack = parts.first().takeIf { it in packs && parts.size > 2 }
        val target = parts.drop(if (pack == null) 0 else 1)
        val local = target.drop(1).joinToString("/")
        return target.first() to (if (pack == null) local else "$pack:$local")
    }

    private fun allowed(root: MapNode): MapNode {
        FORBIDDEN.mapNotNull { root.entries[it] }.forEach {
            sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, "a patch cannot set ${it.key.value}", it.key.pos))
        }
        return MapNode(root.entries - FORBIDDEN.toSet(), root.pos)
    }

    private fun wrong(
        patch: PackPatch,
        message: String,
    ): Nothing? {
        sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, patch.root.pos))
        return null
    }

    private fun isName(text: String) = SEGMENT.matches(text) && text != "." && text != ".."

    private companion object {
        const val BAD_PATH = "a patch path is <category>/<file>.yml or <pack>/<category>/<file>.yml"
        const val UNMATCHED_HINT = "rename the patch to the path of a file that exists, or delete it"
    }
}
