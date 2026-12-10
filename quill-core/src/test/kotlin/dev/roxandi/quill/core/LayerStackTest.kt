package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-08")
class LayerStackTest {
    private val sink = DiagnosticSink()

    @Test
    fun `layers apply in the order of the list — the last one wins`() {
        val layers =
            listOf(
                yaml("{ a: defaults, b: defaults, c: defaults }", "defaults.yml"),
                yaml("{ b: template, c: template }", "things/templates/base.yml"),
                yaml("{ c: file }", "things/box.yml"),
                yaml("{ c: world }", "worlds/nether.yml"),
            )

        val tree = LayerStack.merge(layers, sink)

        plain(tree) shouldBe mapOf("a" to "defaults", "b" to "template", "c" to "world")
        tree["c"]!!.pos shouldBe SourcePos("worlds/nether.yml", 1, 6)
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a layer may delete what the layers before it gave`() {
        val layers = listOf(yaml("{ a: 1, b: 2 }"), yaml("{ a: ~ }"))

        plain(LayerStack.merge(layers, sink)) shouldBe mapOf("b" to "2")
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}
