package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.GoldenFile
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-04")
class TemplateResolverTest {
    private var sink = DiagnosticSink()

    private fun templates(vararg pairs: Pair<String, String>): Map<String, MapNode> =
        pairs.associate { (id, text) -> id to yaml(text, "things/$id.yml") }

    private fun resolve(
        file: String,
        templates: Map<String, MapNode> = emptyMap(),
        constants: Map<String, RawNode> = emptyMap(),
        id: String = "test",
    ): Resolved? =
        TemplateResolver(mapOf("things" to templates), constants, values = valueRegistry())
            .resolve("things", id, yaml(file, "things/$id.yml"), sink)

    private fun tree(
        file: String,
        templates: Map<String, MapNode> = emptyMap(),
        constants: Map<String, RawNode> = emptyMap(),
    ): Any? {
        val resolved = checkNotNull(resolve(file, templates, constants))
        sink.diagnostics.shouldHaveNoDiagnostics()
        return plain(LayerStack.merge(resolved.layers, sink))
    }

    private fun failure(
        file: String,
        templates: Map<String, MapNode> = emptyMap(),
        constants: Map<String, RawNode> = emptyMap(),
        code: String = "QL-CFG-021",
    ): Diagnostic {
        resolve(file, templates, constants) shouldBe null
        sink.diagnostics.codes() shouldBe listOf(code)
        return sink.diagnostics.single()
    }

    @Test
    fun `templates apply from left to right, then the file`() {
        val templates =
            templates(
                "base" to "{ a: base, b: base, c: base, d: base, list: [base] }",
                "left" to "{ extends: base, b: left, c: left, d: left, list+: [left] }",
                "right" to "{ extends: [base], c: right, d: right, list+: [right] }",
            )

        tree("{ extends: [left, right], d: file }", templates) shouldBe
            mapOf(
                "a" to "base",
                "b" to "left",
                "c" to "right",
                "d" to "file",
                "list" to listOf("base", "left", "right"),
            )
    }

    @Test
    fun `a cycle of three files is QL-CFG-010 with its path`() {
        val templates = templates("a" to "extends: b", "b" to "extends: c", "c" to "extends: a")

        val cycle = failure("extends: a", templates, code = "QL-CFG-010")

        cycle.message shouldBe "extends cycle: a -> b -> c -> a"
        cycle.pos shouldBe SourcePos("things/c.yml", 1, 10)
        // A file that is itself in the cycle gets the same path.
        sink = DiagnosticSink()
        resolve("extends: b", templates, id = "a") shouldBe null
        sink.diagnostics.single().message shouldBe "extends cycle: a -> b -> c -> a"
    }

    @Test
    fun `a template that is not found is QL-CFG-012 at its name`() {
        val unknown = failure("extends: [a, ungulate]", templates("a" to "{}"), code = "QL-CFG-012")

        unknown.message shouldBe "there is no template ungulate"
        unknown.pos shouldBe SourcePos("things/test.yml", 1, 14)
        // A reference is an id in the same category (R-CFG-04).
        sink = DiagnosticSink()
        val other = TemplateResolver(mapOf("drops" to mapOf("base" to yaml("{ a: 1 }"))), values = valueRegistry())
        other.resolve("things", "test", yaml("extends: base"), sink) shouldBe null
        sink.diagnostics.codes() shouldBe listOf("QL-CFG-012")
    }

    @Test
    fun `extends takes template names`() {
        listOf("extends: { a: 1 }", "extends: [[a]]", "extends: ~", "extends: 3").forEach {
            sink = DiagnosticSink()
            failure(it)
        }
    }

    @Test
    fun `abstract belongs to the file itself and is not inherited`() {
        val templates = templates("bird" to "{ abstract: true, a: 1 }")

        val child = checkNotNull(resolve("extends: bird", templates))

        child.abstract shouldBe false
        plain(LayerStack.merge(child.layers, sink)) shouldBe mapOf("a" to "1")
        checkNotNull(resolve("abstract: True")).abstract shouldBe true
        checkNotNull(resolve("abstract: false")).abstract shouldBe false
        sink.diagnostics.shouldHaveNoDiagnostics()
        sink = DiagnosticSink()
        failure("abstract: yes")
    }

    @Test
    fun `a child sets the parameters of its templates`() {
        val templates =
            templates(
                "bird" to
                    """
                    params: { item: minecraft:egg, every: 1d, blocks: [grass], speed: 1.0 }
                    product: { item: '${'$'}{item}', every: '${'$'}{every}' }
                    blocks: ${'$'}{blocks}
                    speed: ${'$'}{speed}
                    text: 'seen ${'$'}{blocks} at ${'$'}{speed}'
                    """,
            )

        tree(
            "extends: bird\nparams: { item: 'other:egg', blocks: [a, b] }",
            templates,
        ) shouldBe
            mapOf(
                "product" to mapOf("item" to "other:egg", "every" to "1d"),
                "blocks" to listOf("a", "b"),
                "speed" to "1.0",
                "text" to "seen [a, b] at 1.0",
            )
    }

    @Test
    fun `a parameter overrides a constant`() {
        val constants = mapOf("a" to yaml("a: 1")["a"]!!, "b" to yaml("b: constant")["b"]!!)

        tree("{ params: { b: param }, x: '\${a}', y: '\${b}', z: 'n=\${a}' }", constants = constants) shouldBe
            mapOf("x" to "1", "y" to "param", "z" to "n=1")
        tree("{ params: { a: 2 }, x: '\${a}' }", constants = constants) shouldBe mapOf("x" to "2")
    }

    @Test
    fun `an unknown reference is QL-CFG-011 at its value`() {
        val unknown = failure("a: 1\nb: \${egg}", code = "QL-CFG-011")

        unknown.message shouldBe "unknown parameter \${egg}"
        unknown.pos shouldBe SourcePos("things/test.yml", 2, 4)
        sink = DiagnosticSink()
        failure("b: 'x \${ egg }'", code = "QL-CFG-011")
        // Text that only looks like a reference is left as it is.
        sink = DiagnosticSink()
        tree("b: 'cost \$5 \${'") shouldBe mapOf("b" to "cost \$5 \${")
    }

    @Test
    fun `a parameter keeps the type of its default`() {
        fun file(value: String) = "extends: base\nparams: { p: $value }"

        fun base(default: String) = templates("base" to "params: { p: $default }")

        val accepted =
            listOf(
                "30s" to "1m",
                "0" to "3d",
                "0" to "5",
                "1" to "2.5",
                "true" to "false",
                "text" to "5",
                "minecraft:egg" to "other:egg",
                "[a]" to "[]",
                "{ a: 1 }" to "{}",
                "~" to "5",
                "gold" to "'#ff9f1a'",
                "'18:00'" to "'06:30'",
                "SAT" to "MON",
                "'0 18 * * FRI'" to "'*/5 * * * *'",
                "'22:00-02:00'" to "'08:00-12:00'",
                "'normal(1.0, 0.1)'" to "'uniform(2, 5)'",
            )
        accepted.forEach { (default, value) ->
            sink = DiagnosticSink()
            resolve(file(value), base(default))
            sink.diagnostics.shouldHaveNoDiagnostics()
        }

        val wrong =
            listOf(
                "30s" to "soon",
                "30s" to "5",
                "1" to "text",
                "true" to "1",
                "minecraft:egg" to "egg",
                "text" to "[a]",
                "text" to "~",
                "[a]" to "a",
                "{ a: 1 }" to "[a]",
                "gold" to "soon",
                "'18:00'" to "soon",
                "SAT" to "soon",
                "'0 18 * * FRI'" to "soon",
                "'22:00-02:00'" to "soon",
                "'normal(1.0, 0.1)'" to "soon",
            )
        wrong.forEach { (default, value) ->
            sink = DiagnosticSink()
            val error = failure(file(value), base(default))
            error.pos shouldBe SourcePos("things/test.yml", 2, 14)
        }
    }

    @Test
    fun `a wrong params block or a constant that refers to another is QL-CFG-021`() {
        listOf("params: [a]", "params: { 'a b': 1 }", "params: { a: 1, b: '\${a}' }").forEach {
            sink = DiagnosticSink()
            failure(it)
        }
        sink = DiagnosticSink()
        val constants = mapOf("nested" to yaml("n: '\${a}'")["n"]!!)
        failure("x: '\${nested}'", constants = constants)
    }

    @Test
    fun `a map cannot be part of a string`() {
        val error = failure("{ params: { m: { a: 1 } }, x: 'in \${m}' }")
        error.message shouldBe "\${m} cannot be part of a string"
    }

    @Test
    fun `substitutions that add too much text are refused`() {
        val text = "params: { a: ${"x".repeat(10_000)} }\nb: '" + "\${a}".repeat(200) + "'"

        val error = failure(text)

        error.message shouldBe "parameters expand to too much text"
        error.pos shouldBe SourcePos("things/test.yml", 2, 4)
    }

    @Test
    @Tag("R-CFG-06")
    fun `a parameter only a child declares and nothing uses — QL-CFG-014 with the closest name`() {
        val templates = templates("bird" to "params: { speed: 1.0 }\nfly: '${'$'}{speed}'")

        checkNotNull(resolve("extends: bird\nparams: { sped: 2.0, color: red }", templates))

        sink.diagnostics.codes() shouldBe listOf("QL-CFG-014", "QL-CFG-014")
        val typo = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-014", line = 2, column = 11, file = "things/test.yml")
        typo.severity shouldBe Severity.WARNING
        typo.message shouldBe "parameter sped is not declared by a template and is never used"
        typo.hint shouldBe "did you mean \"speed\"?"
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-014", line = 2, column = 22).hint shouldBe "check the spelling"
    }

    @Test
    @Tag("R-CFG-06")
    fun `a used child parameter, a template parameter or an abstract file — no QL-CFG-014`() {
        // The template declares a parameter nobody uses: that is its own default, not a typo.
        val templates =
            templates(
                "bird" to "params: { speed: 1.0, unused: 1 }\nfly: '${'$'}{speed}'",
                "duck" to "extends: bird\nparams: { extra: 1 }",
            )

        tree("extends: bird\nparams: { speed: 2.0, color: red }\ncolor: 'is ${'$'}{color}'", templates)
        tree("extends: duck", templates)
        checkNotNull(resolve("abstract: true\nextends: bird\nparams: { later: 1 }", templates))
        checkNotNull(resolve("params: { alone: 1 }"))

        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    @Tag("R-CFG-06")
    @Tag("R-CFG-09")
    fun `a parameter only a pack patch declares and nothing uses — QL-CFG-014 at the patch`() {
        val patch = PackPatch("mod", 0, "things/box.yml", yaml("params: { colr: blue }", "packs/mod/patches/b.yml"))
        val applier = PatchApplier(listOf(patch), sink)
        val resolver = TemplateResolver(mapOf("things" to emptyMap()), patches = applier, values = valueRegistry())

        checkNotNull(resolver.resolve("things", "box", yaml("params: { color: red }\nc: '${'$'}{color}'"), sink))

        val warning = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-014", line = 1, column = 11)
        warning.pos.file shouldBe "packs/mod/patches/b.yml"
        warning.hint shouldBe "did you mean \"color\"?"
    }

    @Test
    fun `a chain that is too long is refused`() {
        val chain = (0..100).associate { "t$it" to yaml("extends: t${it + 1}", "things/t$it.yml") }

        val error = failure("extends: t0", chain)

        error.message shouldBe "more than 64 templates extend one another"
    }

    @Test
    @Tag("R-CFG-05")
    @Tag("R-CFG-06")
    @Tag("R-CFG-07")
    @Tag("R-CFG-09")
    fun `the examples merge into the tree of the manual`() {
        val source = ContentSource(FixtureLoader.root, listOf(Category("things", "things")))
        source.sink.diagnostics.shouldHaveNoDiagnostics()
        val trees = source.files.mapNotNull { file -> (file.root as? MapNode)?.let { file.id to it } }.toMap()
        val patchPath = "packs/demo/patches/things/box.yml"
        val patch = PackPatch("demo", 10, "things/box.yml", yaml(FixtureLoader.text(patchPath), patchPath))
        val patches = PatchApplier(listOf(patch), sink, setOf("demo"))
        val resolver = TemplateResolver(mapOf("things" to trees), patches = patches, values = valueRegistry())

        val golden =
            listOf(
                "box" to "things-box.json",
                "values" to "things-values.json",
                "demo:crate" to "things-crate.json",
            )
        val abstract = ArrayList<Boolean>()
        golden.forEach { (id, name) ->
            val resolved = checkNotNull(resolver.resolve("things", id, trees.getValue(id), sink))
            abstract += resolved.abstract
            GoldenFile.assertMatches(name, json(LayerStack.merge(resolved.layers, sink)))
        }
        // R-CFG-05: an abstract template is compiled, but it is not an object of the consumer.
        abstract shouldBe listOf(false, false, false)
        listOf("templates/base", "templates/loud").map { id ->
            checkNotNull(resolver.resolve("things", id, trees.getValue(id), sink)).abstract
        } shouldBe listOf(true, true)
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}
