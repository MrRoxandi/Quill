package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val PATHS =
    MergeRules(accumulate = setOf("transitions"), pathOps = true, pathContainers = setOf("regions", "states"))

// A behavior: regions, states inside them and a list of named options.
private const val BEHAVIOR =
    """
    regions:
      activity:
        states:
          idle:
            choose:
              options:
                - graze: 3
                - rest: 1
            transitions: [walk]
          walk: { speed: 1 }
        list:
          - { id: first, v: 1 }
          - { id: second, v: 2 }
    """

@Tag("R-CFG-15")
class PathOpsTest {
    private var sink = DiagnosticSink()

    private fun merge(
        vararg layers: String,
        rules: MergeRules = PATHS,
    ): Any? = plain(LayerStack.merge(layers.map { yaml(it) }, sink, rules = rules))

    /** The activity region of [BEHAVIOR] after [layer]. */
    private fun activity(layer: String): Map<*, *> {
        val tree = merge(BEHAVIOR, layer) as Map<*, *>
        return (tree["regions"] as Map<*, *>)["activity"] as Map<*, *>
    }

    private fun idle(layer: String) = (activity(layer)["states"] as Map<*, *>)["idle"] as Map<*, *>

    private fun Path.content(
        path: String,
        text: String,
    ) = resolve(path).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

    @Test
    fun `override — replaces a key, through the containers and in named list elements`() {
        idle("override: { activity.idle.choose.options.graze: 9 }")["choose"] shouldBe
            mapOf("options" to listOf(mapOf("graze" to "9"), mapOf("rest" to "1")))
        // A full path without containers finds the same place.
        idle("override: { regions.activity.states.idle.transitions: [run] }")["transitions"] shouldBe listOf("run")
        activity("override: { activity.list.second.v: 5 }")["list"] shouldBe
            listOf(mapOf("id" to "first", "v" to "1"), mapOf("id" to "second", "v" to "5"))
        activity("override: { activity.list.first: { id: first, v: 0 } }")["list"] shouldBe
            listOf(mapOf("id" to "first", "v" to "0"), mapOf("id" to "second", "v" to "2"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `override of a path that does not exist — QL-CFG-015 at the path and nothing is created`() {
        val text =
            """
            override:
              activity.idle.choose.options.sleep: 2
              activity.walk.speed.x: 1
              ghost: 1
            """

        merge(BEHAVIOR, text) shouldBe merge(BEHAVIOR)

        sink.diagnostics.codes() shouldBe listOf("QL-CFG-015", "QL-CFG-015", "QL-CFG-015")
        val first = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-015", file = "test.yml", line = 2, column = 3)
        first.message shouldBe """override: there is no path "activity.idle.choose.options.sleep""""
        first.hint shouldBe "a path names keys that the layers before this one already have"
    }

    @Test
    fun `add — merges a map, appends a list and creates a missing last key`() {
        val idle =
            idle(
                """
                add:
                  activity.idle: { choose: { options+: [{ play: 2 }] }, transitions: [run] }
                  activity.states.sleep: { speed: 0 }
                """,
            )
        idle["transitions"] shouldBe listOf("walk", "run")
        idle["choose"] shouldBe
            mapOf("options" to listOf(mapOf("graze" to "3"), mapOf("rest" to "1"), mapOf("play" to "2")))
        (activity("add: { activity.states.sleep: { speed: 0 } }")["states"] as Map<*, *>)["sleep"] shouldBe
            mapOf("speed" to "0")
        activity("add: { activity.list: [{ id: third }] }")["list"] shouldBe
            listOf(mapOf("id" to "first", "v" to "1"), mapOf("id" to "second", "v" to "2"), mapOf("id" to "third"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `add — a missing step of the path is QL-CFG-015, a value of another shape is QL-CFG-021`() {
        merge(BEHAVIOR, "add: { activity.ghost.x: 1 }") shouldBe merge(BEHAVIOR)
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-015", line = 1, column = 8)

        sink = DiagnosticSink()
        merge(BEHAVIOR, "add: { activity.list.third: 1 }") shouldBe merge(BEHAVIOR)
        sink.diagnostics.codes() shouldBe listOf("QL-CFG-015")

        sink = DiagnosticSink()
        merge(BEHAVIOR, "add:\n  activity.idle.transitions: { a: 1 }\n  activity.walk.speed: 2") shouldBe
            merge(BEHAVIOR)
        sink.diagnostics.codes() shouldBe listOf("QL-CFG-021", "QL-CFG-021")
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", line = 2, column = 30)
    }

    @Test
    fun `remove — deletes keys, keys in containers and list elements`() {
        val activity = activity("remove: [activity.walk, activity.idle.choose.options.rest, activity.list.first]")

        (activity["states"] as Map<*, *>).keys shouldBe setOf("idle")
        activity["list"] shouldBe listOf(mapOf("id" to "second", "v" to "2"))
        idle("remove: activity.idle.choose.options.graze")["choose"] shouldBe
            mapOf("options" to listOf(mapOf("rest" to "1")))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `remove of a path that does not exist — QL-CFG-015 at that path`() {
        merge(BEHAVIOR, "remove:\n  - activity.walk\n  - activity.walk") shouldBe
            merge(BEHAVIOR, "remove: [activity.walk]")

        sink.diagnostics
            .shouldHaveDiagnostic("QL-CFG-015", line = 3, column = 5)
            .message shouldBe """remove: there is no path "activity.walk""""
    }

    @Test
    fun `a malformed operation block or path — QL-CFG-021 and nothing changes`() {
        listOf(
            "override: [a]",
            "add: 1",
            "remove: [{ a: 1 }]",
            "remove: ~",
            "override: { activity..idle: 1 }",
        ).forEach { layer ->
            sink = DiagnosticSink()
            merge(BEHAVIOR, layer) shouldBe merge(BEHAVIOR)
            sink.diagnostics.codes() shouldBe listOf("QL-CFG-021")
        }
    }

    @Test
    fun `the operations — after the keys of their layer, in the order override, add, remove, and not in the tree`() {
        merge(
            "{ a: { b: 1 } }",
            "{ a: { c: 2 }, remove: [a.c, a.d], add: { a.d: 3 }, override: { a.c: 4 } }",
        ) shouldBe mapOf("a" to mapOf("b" to "1"))
        merge("{ a: { b: 1 } }", "{ override: { a.b: 2 } }", "{ a: { b: 3 } }") shouldBe mapOf("a" to mapOf("b" to "3"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a category without path operations — override, add and remove are ordinary keys`() {
        merge("{ a: 1 }", "{ override: { a: 2 }, add: [x], remove: [a] }", rules = MergeRules()) shouldBe
            mapOf("a" to "1", "override" to mapOf("a" to "2"), "add" to listOf("x"), "remove" to listOf("a"))
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `operations in a file, a pack patch and a consumer layer — each applies when its layer is merged`(
        @TempDir root: Path,
    ) {
        root.content("behaviors/base.yml", "abstract: true\n" + BEHAVIOR.trimIndent())
        root.content("behaviors/cow.yml", "extends: base\noverride: { activity.walk.speed: 2 }")
        root.content("packs/mod/pack.yml", "id: mod")
        root.content("packs/mod/patches/behaviors/cow.yml", "remove: [activity.list.first]")
        root.content("behaviors/bad.yml", "extends: base\nremove: [activity.ghost]")
        val world = yaml("add: { activity.idle.transitions: [swim] }", "worlds/sea.yml")
        val compiler = ContentCompiler(SchemaRegistry(), extraLayers = { _, _ -> listOf(world) })
        val category = Category("behaviors", "behaviors", PATHS)

        val result = compiler.compile(ContentSource(root, listOf(category)))

        result.diagnostics.shouldHaveDiagnostic("QL-CFG-015", file = "behaviors/bad.yml", line = 2, column = 10)
        result.diagnostics.size shouldBe 1
        result.snapshot shouldBe null

        root.resolve("behaviors/bad.yml").toFile().delete()
        val cow =
            checkNotNull(compiler.compile(ContentSource(root, listOf(category))).snapshot?.find("behaviors", "cow"))
        val activity = (plain(cow.tree) as Map<*, *>)["regions"].let { (it as Map<*, *>)["activity"] as Map<*, *> }
        val states = activity["states"] as Map<*, *>
        states["walk"] shouldBe mapOf("speed" to "2")
        (states["idle"] as Map<*, *>)["transitions"] shouldBe listOf("walk", "swim")
        activity["list"] shouldBe listOf(mapOf("id" to "second", "v" to "2"))
    }
}
