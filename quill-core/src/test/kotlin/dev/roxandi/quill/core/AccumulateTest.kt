package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val COLLECTING = MergeRules(accumulate = setOf("transitions", "interrupts"))

@Tag("R-CFG-14")
class AccumulateTest {
    private var sink = DiagnosticSink()

    private fun merge(
        vararg layers: String,
        rules: MergeRules = COLLECTING,
    ): Any? = plain(LayerStack.merge(layers.map { yaml(it) }, sink, rules = rules))

    private fun Path.content(
        path: String,
        text: String,
    ) = resolve(path).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

    @Test
    fun `an accumulating key at any depth — the lists of every layer are collected in order`() {
        merge(
            "{ transitions: [a], states: { idle: { transitions: [b], interrupts: [x] } } }",
            "{ transitions: [c], states: { idle: { transitions: [d] } } }",
            "{ states: { idle: { interrupts: [y] }, walk: { transitions: [e] } } }",
        ) shouldBe
            mapOf(
                "transitions" to listOf("a", "c"),
                "states" to
                    mapOf(
                        "idle" to mapOf("transitions" to listOf("b", "d"), "interrupts" to listOf("x", "y")),
                        "walk" to mapOf("transitions" to listOf("e")),
                    ),
            )
        // The first list of a key has nothing to add to, and that is not QL-CFG-013.
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a suffix on an accumulating key — ! replaces, - removes, + appends and ~ deletes`() {
        val base = "transitions: [a, b]"

        merge(base, "transitions!: [c]") shouldBe mapOf("transitions" to listOf("c"))
        merge(base, "transitions-: [a]") shouldBe mapOf("transitions" to listOf("b"))
        merge(base, "transitions+: [c]") shouldBe mapOf("transitions" to listOf("a", "b", "c"))
        merge(base, "transitions: ~") shouldBe emptyMap<String, Any>()
        merge(base, "transitions: ~", "transitions: [c]") shouldBe mapOf("transitions" to listOf("c"))
        // Both forms in one layer apply one after the other.
        merge(base, "{ transitions: [c], transitions+: [d] }") shouldBe
            mapOf("transitions" to listOf("a", "b", "c", "d"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a value that is not a list on both sides — replaced by R-CFG-07`() {
        merge("transitions: [a]", "transitions: none") shouldBe mapOf("transitions" to "none")
        merge("transitions: none", "transitions: [a]") shouldBe mapOf("transitions" to listOf("a"))
        merge("transitions: [a]", "transitions: { b: 1 }") shouldBe mapOf("transitions" to mapOf("b" to "1"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a category without accumulating keys — the list is replaced as before`() {
        merge("transitions: [a]", "transitions: [b]", rules = MergeRules()) shouldBe
            mapOf("transitions" to listOf("b"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a chain of three templates, a pack patch and a consumer layer — every list is collected`(
        @TempDir root: Path,
    ) {
        root.content("behaviors/animal.yml", "abstract: true\nstates: { idle: { transitions: [animal] } }")
        root.content("behaviors/herd.yml", "abstract: true\nextends: animal\nstates: { idle: { transitions: [herd] } }")
        root.content("behaviors/prey.yml", "abstract: true\nextends: herd\nstates: { idle: { transitions: [prey] } }")
        root.content("behaviors/cow.yml", "extends: prey\nstates: { idle: { transitions: [cow] } }")
        root.content("packs/mod/pack.yml", "id: mod")
        root.content("packs/mod/patches/behaviors/cow.yml", "states: { idle: { transitions: [patch] } }")
        val world = yaml("states: { idle: { transitions: [world] } }", "worlds/nether.yml")
        val compiler = ContentCompiler(SchemaRegistry(), extraLayers = { _, _ -> listOf(world) })

        val result = compiler.compile(ContentSource(root, listOf(Category("behaviors", "behaviors", COLLECTING))))

        result.diagnostics.shouldHaveNoDiagnostics()
        val cow = checkNotNull(result.snapshot?.find("behaviors", "cow")).tree
        plain(cow) shouldBe
            mapOf(
                "states" to
                    mapOf("idle" to mapOf("transitions" to listOf("animal", "herd", "prey", "cow", "patch", "world"))),
            )
    }
}
