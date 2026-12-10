package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-09")
class PatchApplierTest {
    private var sink = DiagnosticSink()

    private fun patch(
        pack: String,
        priority: Int,
        path: String,
        text: String,
    ) = PackPatch(pack, priority, path, yaml(text, "packs/$pack/patches/$path"))

    @Test
    fun `two packs patch one file in the order of priority`() {
        val patches =
            listOf(
                patch("strong", 10, "things/griffin.yml", "{ a: strong, list+: [strong] }"),
                patch("weak", 1, "things/griffin.yml", "{ a: weak, b: weak, list+: [weak] }"),
                // Equal priority: by the id of the pack.
                patch("zeta", 1, "things/griffin.yml", "{ list+: [zeta] }"),
                patch("other", 99, "things/horse.yml", "a: other"),
            )
        val applier = PatchApplier(patches, sink)

        val layers = applier.apply("things", "griffin", yaml("{ a: file, b: file, list: [file] }"))

        plain(LayerStack.merge(layers, sink)) shouldBe
            mapOf("a" to "strong", "b" to "weak", "list" to listOf("file", "weak", "zeta", "strong"))
        applier.apply("things", "values", yaml("{}")).size shouldBe 1
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a pack patches a file of another pack`() {
        val applier =
            PatchApplier(
                listOf(patch("mod", 0, "winter/things/frost.yml", "a: patched")),
                sink,
                setOf("winter", "mod"),
            )

        plain(applier.apply("things", "winter:frost", yaml("a: own")).last()) shouldBe mapOf("a" to "patched")
        // Without the pack in the set, the first segment is the category of a file of the root.
        plain(applier.apply("things", "frost", yaml("a: own")).last()) shouldBe mapOf("a" to "own")
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a patch that sets what a file is is QL-CFG-021`() {
        val applier =
            PatchApplier(
                listOf(patch("mod", 0, "things/x.yml", "{ extends: a, id: b, abstract: true, c: 1 }")),
                sink,
            )

        sink.diagnostics.codes() shouldBe List(3) { "QL-CFG-021" }
        plain(applier.apply("things", "x", yaml("{}")).last()) shouldBe mapOf("c" to "1")
    }

    @Test
    fun `a patch path outside the format is QL-CFG-021`() {
        listOf("things.yml", "../things/x.yml", "things/../x.yml", "things/x.txt").forEach { path ->
            sink = DiagnosticSink()
            PatchApplier(listOf(patch("mod", 0, path, "a: 1")), sink)
            sink.diagnostics.codes() shouldBe listOf("QL-CFG-021")
            sink.diagnostics
                .single()
                .pos.file shouldBe "packs/mod/patches/$path"
        }
    }

    @Test
    fun `a patched template changes its children and the child still wins`() {
        val templates = mapOf("templates/base" to yaml("{ a: plain, b: plain }", "things/templates/base.yml"))
        val applier = PatchApplier(listOf(patch("mod", 0, "things/templates/base.yml", "{ a: patched }")), sink)
        val resolver = TemplateResolver(mapOf("things" to templates), patches = applier, values = valueRegistry())

        val resolved =
            checkNotNull(resolver.resolve("things", "box", yaml("{ extends: templates/base, b: own }"), sink))

        plain(LayerStack.merge(resolved.layers, sink)) shouldBe mapOf("a" to "patched", "b" to "own")
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}
