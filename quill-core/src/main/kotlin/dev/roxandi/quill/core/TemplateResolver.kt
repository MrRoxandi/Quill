package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry

// A limit against broken configs; real chains are a few templates long.
private const val MAX_CHAIN = 64

// What describes a file itself rather than its values.
private val HEADER = setOf("id", "abstract", "extends", "params")

/** What a file resolved to: its own [abstract] flag, the trees to merge and the parameters they gave. */
public data class Resolved(
    /** Whether the file is `abstract: true` (R-CFG-05): it takes part in the compilation of its descendants only. */
    public val abstract: Boolean,
    /** The trees from the base template to the file itself, in the order of R-CFG-08. */
    public val layers: List<MapNode>,
    /** The parameters after all `params:` blocks, for a compiler of a section that resolves them later. */
    public val params: Map<String, RawNode> = emptyMap(),
)

/**
 * The graph of `extends` (R-CFG-04 … R-CFG-06): the templates of a file apply from left to right, then the file
 * itself, and `${name}` in any of them is a parameter or a constant of the consumer.
 *
 * [templates] are the trees a reference may name, by the [Category.name] of the files and then by their id
 * (R-CFG-02), such as `templates/base` or `winter:frost`; a reference is looked up in the category of the file
 * (R-CFG-04), and one without a prefix in the own pack first and then in the content root (R-CFG-03).
 * [constants] are the consumer's values for `${name}`, for example the `constants` of its `config.yml`.
 */
public class TemplateResolver(
    private val templates: Map<String, Map<String, MapNode>>,
    private val constants: Map<String, RawNode> = emptyMap(),
    private val patches: PatchApplier? = null,
    private val values: ValueRegistry,
) {
    /**
     * The layers of the file [id] of [category] with [root]; null when the file cannot be resolved, and [sink] tells
     * why.
     */
    public fun resolve(
        category: String,
        id: String,
        root: MapNode,
        sink: DiagnosticSink,
    ): Resolved? {
        val before = sink.diagnostics.size
        val chain = Chain(category, sink)
        // The file is a template of its category too, so a chain that reaches it is a cycle.
        chain.path += id
        chain.parents(id, root)
        val own = chain.layers.size
        chain.add(id, root)
        val abstract = flag(root["abstract"], sink)

        // All parameters first: a template uses the values of its children.
        val substitutor = ParamSubstitutor(constants, values, sink)
        chain.layers.forEachIndexed { index, layer ->
            // The file itself when it extends a template, and its patches, are the children whose names may be typos.
            val child = index > own || (index == own && "extends" in root.entries)
            layer["params"]?.let { substitutor.declare(it, child) }
        }
        if (failed(sink, before)) return null
        val layers = chain.layers.map { substitutor.substitute(MapNode(it.entries - HEADER, it.pos)) }
        // The children of an abstract file may be the ones that use its parameters.
        if (!abstract) substitutor.warnUnused()
        return Resolved(abstract, layers, substitutor.values()).takeUnless { failed(sink, before) }
    }

    private fun failed(
        sink: DiagnosticSink,
        before: Int,
    ) = sink.diagnostics.drop(before).any { it.severity == Severity.ERROR }

    private fun flag(
        node: RawNode?,
        sink: DiagnosticSink,
    ): Boolean =
        when {
            node == null -> {
                false
            }

            node is ScalarNode && node.type == ScalarType.BOOL -> {
                node.value.lowercase() == "true"
            }

            else -> {
                sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, "abstract must be true or false", node.pos))
                false
            }
        }

    private inner class Chain(
        private val category: String,
        private val sink: DiagnosticSink,
    ) {
        /** From the base templates to the closest ones. */
        val layers = ArrayList<MapNode>()

        /** The ids being visited now, to find cycles. */
        val path = ArrayList<String>()

        // A template reached twice applies once, where it is reached first.
        private val done = HashSet<String>()

        // R-CFG-04: a reference is an id in the category of the file, never in another category.
        private val files = templates[category].orEmpty()

        /** The layer of one file and the patches of it (R-CFG-09). */
        fun add(
            id: String,
            tree: MapNode,
        ) {
            (patches?.apply(category, id, tree) ?: listOf(tree)).forEach { layers += it }
        }

        fun parents(
            id: String,
            root: MapNode,
        ) {
            val extends = root["extends"] ?: return
            val names = (extends as? ListNode)?.items ?: listOf(extends)
            names.forEach { visit(packOf(id), it) }
        }

        private fun visit(
            pack: String,
            node: RawNode,
        ) {
            val name = (node as? ScalarNode)?.takeIf { it.type == ScalarType.STRING }?.value
            if (name == null) {
                sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, "extends takes template names", node.pos))
                return
            }
            // A pack file finds a template of its own pack before a template without a prefix.
            val id = "$pack:$name".takeIf { pack.isNotEmpty() && it in files } ?: name
            val root = files[id]
            when {
                root == null -> {
                    sink.report(Diagnostic(DiagnosticCode.TEMPLATE_NOT_FOUND, "there is no template $name", node.pos))
                }

                id in path -> {
                    val cycle = (path.drop(path.indexOf(id)) + id).joinToString(" -> ")
                    sink.report(Diagnostic(DiagnosticCode.EXTENDS_CYCLE, "extends cycle: $cycle", node.pos))
                }

                path.size >= MAX_CHAIN -> {
                    sink.report(
                        Diagnostic(
                            DiagnosticCode.VALUE_TYPE,
                            "more than $MAX_CHAIN templates extend one another",
                            node.pos,
                        ),
                    )
                }

                id !in done -> {
                    path += id
                    parents(id, root)
                    path.removeLast()
                    done += id
                    add(id, root)
                }
            }
        }
    }
}

private fun packOf(id: String): String = id.substringBefore(':', "")
