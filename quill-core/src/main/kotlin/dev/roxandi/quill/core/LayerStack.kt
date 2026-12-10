package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry

/**
 * The layers of one object in the order of R-CFG-08: the consumer's `defaults`, the templates of `extends`, the file
 * itself and the consumer's own extra layers. Every layer is merged over the previous ones by R-CFG-07, so the last
 * one wins; the position of every value shows the layer that set it.
 */
public object LayerStack {
    /** [layers] applied in order to an empty tree; no layers give an empty tree. [values] read `"*N"` (R-CFG-07). */
    @JvmOverloads
    public fun merge(
        layers: List<MapNode>,
        sink: DiagnosticSink,
        values: ValueRegistry = ValueRegistry(),
    ): MapNode {
        val merger = Merger(sink, values)
        val empty = MapNode(emptyMap(), layers.firstOrNull()?.pos ?: SourcePos("", 1, 1))
        return layers.fold(empty) { merged, layer -> merger.merge(merged, layer) }
    }
}
