package dev.roxandi.quill.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

private val PATCH_EXTENSIONS = setOf("yml", "yaml")

/** One compiled file: where it came from and the [tree] that the layers of R-CFG-04 … R-CFG-09 left. */
public data class CompiledObject(
    /** The [Category.name] of the file. */
    public val category: String,
    /** The id of the file (R-CFG-02), such as `templates/sky_crate` or `winter:frost`. */
    public val id: String,
    /** The id of the pack the file belongs to; null for a file of the content root. */
    public val pack: String?,
    /** The merged tree after the checks of its schema. */
    public val tree: MapNode,
)

/** The content of one successful compilation (R-CFG-10); it is never changed after [ContentCompiler] built it. */
public data class ContentSnapshot(
    /** Every compiled file, in the order of the content root and its packs. */
    public val objects: List<CompiledObject>,
) {
    // Indexed once: the objects keep their order, and a repeated id keeps its first object.
    private val byCategory: Map<String, List<CompiledObject>> = objects.groupBy { it.category }
    private val byId: Map<Pair<String, String>, CompiledObject> =
        HashMap<Pair<String, String>, CompiledObject>().also { index ->
            objects.forEach { index.putIfAbsent(it.category to it.id, it) }
        }

    /** The objects of [category]. */
    public fun of(category: String): List<CompiledObject> = byCategory[category].orEmpty()

    /** The object [id] of [category], or null when the content has none. */
    public fun find(
        category: String,
        id: String,
    ): CompiledObject? = byId[category to id]
}

/** What a compilation gave: a [snapshot] of every file, or only the [diagnostics] that stopped it (R-CFG-10). */
public data class CompileResult(
    /** The content, or null when at least one error was reported. */
    public val snapshot: ContentSnapshot?,
    /** Everything the loader, the resolver, the merger and the schemas reported, for every file (R-CFG-11). */
    public val diagnostics: List<Diagnostic>,
) {
    /** Whether the content cannot replace the current one. */
    public fun hasErrors(): Boolean = diagnostics.any { it.severity == Severity.ERROR }
}

/**
 * Compiles every file of a [ContentSource] in one pass: the templates of `extends`, their parameters, the merge
 * suffixes, the patches of the packs and the schema of the category (R-CFG-04 … R-CFG-11).
 *
 * Compilation is atomic (R-CFG-10): the [CompileResult.snapshot] is null as soon as one error was reported, while the
 * diagnostics of every file are still collected (R-CFG-11). A category without a schema is compiled without checks.
 * The consumer's own [checks], such as references between objects, see the whole content before it is returned, so
 * their errors keep the snapshot back as the library's do.
 */
public class ContentCompiler(
    /** The schemas of the categories, with the value types of the consumer. */
    public val schemas: SchemaRegistry,
    /** The values of `${name}` that are not parameters of a template, such as the `constants` of `config.yml`. */
    public val constants: Map<String, RawNode> = emptyMap(),
    /** The consumer's own layers of R-CFG-08 that go after the file, such as `worlds/<world>.yml`. */
    public val extraLayers: (category: String, id: String) -> List<MapNode> = { _, _ -> emptyList() },
    /**
     * The consumer's checks of the compiled content, run once when the library reported no error, with the codes of
     * the consumer (see [Code]); an error reported here makes the snapshot null (R-CFG-10).
     */
    public val checks: (snapshot: ContentSnapshot, sink: DiagnosticSink) -> Unit = { _, _ -> },
) {
    /**
     * Compiles the files of [source]; the diagnostics of the source itself are part of the result.
     * @throws IllegalStateException when a schema refers to a section that is not defined (R-SCM-06).
     */
    public fun compile(source: ContentSource): CompileResult {
        schemas.checkReferences()
        val sink = DiagnosticSink()
        sink.report(source.sink.diagnostics)
        val validator = SchemaValidator(schemas, sink)
        val patches = patchesOf(source, sink)
        val resolver = TemplateResolver(templatesOf(source), constants, patches, schemas.values)
        val rules = source.categories.associate { it.name to it.rules }
        val objects = ArrayList<CompiledObject>()
        source.files.forEach { file ->
            val root = file.root
            when {
                // An empty file has nothing to compile; a broken one already reported QL-CFG-001.
                root == null -> {
                }

                root !is MapNode -> {
                    val message = "a content file must be a map of keys"
                    sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, root.pos))
                }

                else -> {
                    compileFile(file, root, resolver, validator, rules, sink)?.let(objects::add)
                }
            }
        }
        patches.reportUnmatched(source.files.mapTo(HashSet()) { it.category to it.id })
        val candidate = ContentSnapshot(objects.toList())
        // Run on whole content only: with a file missing, a reference check would report what is not wrong.
        if (!sink.hasErrors()) checks(candidate, sink)
        val snapshot = candidate.takeUnless { sink.hasErrors() }
        return CompileResult(snapshot, sink.diagnostics.toList())
    }

    /** One file, or null when it is abstract (R-CFG-05) or cannot be resolved: [sink] already tells why. */
    @Suppress("LongParameterList")
    private fun compileFile(
        file: ContentFile,
        root: MapNode,
        resolver: TemplateResolver,
        validator: SchemaValidator,
        rules: Map<String, MergeRules>,
        sink: DiagnosticSink,
    ): CompiledObject? {
        val resolved = resolver.resolve(file.category, file.id, root, sink)
        return if (resolved == null || resolved.abstract) {
            null
        } else {
            val layers = resolved.layers + extraLayers(file.category, file.id)
            val merged = LayerStack.merge(layers, sink, schemas.values, rules.getValue(file.category))
            CompiledObject(file.category, file.id, file.pack, validator.validate(file.category, merged))
        }
    }

    private fun templatesOf(source: ContentSource): Map<String, Map<String, MapNode>> =
        source.files
            .filter { it.root is MapNode }
            .groupBy { it.category }
            .mapValues { (_, files) -> files.associate { it.id to (it.root as MapNode) } }

    /** The patches of every loaded pack (R-CFG-09): `packs/<pack>/patches/<category>/<file>.yml`. */
    private fun patchesOf(
        source: ContentSource,
        sink: DiagnosticSink,
    ): PatchApplier {
        val patches = ArrayList<PackPatch>()
        source.packs.forEach { pack ->
            val dir = source.packFolders[pack.id]?.resolve(PATCHES) ?: return@forEach
            if (!dir.isDirectory()) return@forEach
            listOrReport("packs/${dir.parent.name}/$PATCHES", sink) {
                Files.walk(dir).use { paths ->
                    paths
                        .filter { it.isRegularFile() && it.extension.lowercase() in PATCH_EXTENSIONS }
                        .filter { !dir.relativize(it).hasHiddenSegment() }
                        .toList()
                        .sorted()
                }
            }.forEach { file -> patchOf(pack, dir, file, sink)?.let(patches::add) }
        }
        return PatchApplier(patches, sink, source.packs.map { it.id }.toSet())
    }

    @Suppress("ReturnCount")
    private fun patchOf(
        pack: PackInfo,
        dir: Path,
        file: Path,
        sink: DiagnosticSink,
    ): PackPatch? {
        val relative = dir.relativize(file).invariantSeparatorsPathString
        // The path a diagnostic shows, with the folder the pack lives in rather than its id (R-CFG-02).
        val path = "packs/${dir.parent.name}/$PATCHES/$relative"
        val text = readOrReport(file, path, sink) ?: return null
        val result = YamlLoader.load(path, text)
        sink.report(result.diagnostics)
        val root = result.root as? MapNode
        if (root == null) {
            if (result.diagnostics.isEmpty()) {
                val where = SourcePos(path, 1, 1)
                sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, "a patch must be a map of keys", where))
            }
            return null
        }
        return PackPatch(pack.id, pack.priority, relative, root)
    }

    private companion object {
        const val PATCHES = "patches"
    }
}
