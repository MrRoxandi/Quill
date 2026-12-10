package dev.roxandi.quill.core

/** The events of the `things` category of `docs/examples`. */
internal val THING_EVENTS: Set<String> = setOf("start", "tick", "finish")

/**
 * The schema of `things` as `docs/examples/README.md` describes it, plus a key that needs a feature, so that a test
 * can report the feature as absent (R-SCM-05).
 */
internal fun thingsRegistry(has: (String) -> Boolean = { true }): SchemaRegistry =
    SchemaRegistry(values = valueRegistry(), hasFeature = has).apply {
        schema("things") {
            key("name", text())
            key("size", int(1..100))
            key("lock", duration())
            key("tags", list(text()))
            key("meta") {
                key("color", color())
                key("shape", choice("square", "circle"))
            }
            key("weights", map(text()))
            open("samples")
            key("on", handlers(THING_EVENTS))
            key("flag", text(), requiresFeature = "worldguard")
        }
    }

/** The value registry of the examples: the unit `b` of a ratio is registered by the consumer (R-VAL-02). */
internal fun valueRegistry() =
    dev.roxandi.quill.core.value.ValueRegistry().apply {
        registerRatioUnit("b")
    }

/** The schema of a category with the single key `key`, for a table of accepted and refused values. */
internal fun oneKey(type: SchemaScope.() -> SchemaType): SchemaRegistry =
    SchemaRegistry(values = valueRegistry()).apply {
        schema("things") { key("key", type()) }
    }

/** [text] checked as the `things` category of [thingsRegistry]; the diagnostics go to [sink]. */
internal fun SchemaRegistry.check(
    text: String,
    sink: DiagnosticSink = DiagnosticSink(),
): Pair<MapNode, List<Diagnostic>> {
    val tree = SchemaValidator(this, sink).validate("things", yaml(text))
    return tree to sink.diagnostics
}
