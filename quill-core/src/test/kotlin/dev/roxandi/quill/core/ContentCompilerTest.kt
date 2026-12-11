package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val THINGS_CATEGORIES = listOf(Category("things", "things"))

private fun Path.content(
    path: String,
    text: String,
): Path =
    resolve(path).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

@Tag("R-CFG-10")
@Tag("R-CFG-11")
class ContentCompilerTest {
    /** The snapshot of `docs/examples`. */
    private fun examples(): ContentSnapshot {
        val source = ContentSource(FixtureLoader.root, THINGS_CATEGORIES)
        return checkNotNull(ContentCompiler(thingsRegistry()).compile(source).snapshot)
    }

    @Test
    fun `the examples — one snapshot without diagnostics`() {
        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(FixtureLoader.root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        val snapshot = checkNotNull(result.snapshot)
        snapshot.of("things").map { it.id } shouldBe listOf("box", "values", "demo:crate")
        snapshot.find("things", "templates/base") shouldBe null
        snapshot.find("things", "missing") shouldBe null
    }

    @Test
    fun `the examples — the layers of the templates, the suffixes and the patch of the pack`() {
        val box = checkNotNull(examples().find("things", "box")).tree

        // 20 from loud, "*1.5" in the file, "+5" from the patch of the pack (R-CFG-07, R-CFG-09).
        plain(box["size"]) shouldBe "35"
        plain(box["name"]) shouldBe "Thing box"
        plain(box["lock"]) shouldBe "90s"
        plain(box["tags"]) shouldBe listOf("alpha", "gamma", "delta", "from_pack")
        // `meta!` replaced the map of the template.
        plain(box["meta"]) shouldBe mapOf("shape" to "circle")
        val handlers = plain(box["on"]) as Map<*, *>
        handlers.keys shouldBe setOf("start", "tick{every=5s}")
    }

    @Test
    fun `a file of a pack — takes a template of the root and its own parameters`() {
        val crate = checkNotNull(examples().find("things", "demo:crate"))

        crate.pack shouldBe "demo"
        plain(crate.tree["name"]) shouldBe "Thing crate"
        plain(crate.tree["lock"]) shouldBe "60s"
    }

    @Test
    fun `an error in one file — the diagnostics of the others are collected and no snapshot is made`(
        @TempDir root: Path,
    ) {
        root.content("things/good.yml", "name: box\nsize: 3")
        root.content("things/bad.yml", "name: box\nsize: fast")
        root.content("things/missing.yml", "size: 3")
        root.content("things/broken.yml", "a: [1, }")

        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("name", text(), required = true)
                    key("size", int(1..6))
                }
            }
        val result = ContentCompiler(registry).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.hasErrors() shouldBe true
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "things/broken.yml")
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-021", file = "things/bad.yml", line = 2, column = 7)
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-022", file = "things/missing.yml", line = 1, column = 1)
        // The good file of the same pass is not the reason for a diagnostic.
        result.diagnostics.map { it.pos.file }.toSet() shouldBe
            setOf("things/broken.yml", "things/bad.yml", "things/missing.yml")
    }

    @Test
    fun `a required key — checked only for a file that is not abstract`(
        @TempDir root: Path,
    ) {
        root.content("things/templates/base.yml", "abstract: true\nsize: 3")
        root.content("things/box.yml", "extends: templates/base\nname: box")

        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("name", text(), required = true)
                    key("size", int(1..6))
                }
            }
        val result = ContentCompiler(registry).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        result.snapshot!!.of("things").map { it.id } shouldBe listOf("box")
    }

    @Test
    fun `a required key of a template — reported for the file that inherits it`(
        @TempDir root: Path,
    ) {
        root.content("things/templates/base.yml", "abstract: true\nsize: 3")
        root.content("things/box.yml", "extends: templates/base")

        val registry =
            SchemaRegistry().apply {
                schema("things") { key("name", text(), required = true) }
            }
        val result = ContentCompiler(registry).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-022", file = "things/box.yml")
    }

    @Test
    fun `a key of an absent feature — a warning, the rule is off and the rest loads`(
        @TempDir root: Path,
    ) {
        root.content("things/box.yml", "name: box\nflag: on")
        root.content("things/other.yml", "name: other")

        val result = ContentCompiler(thingsRegistry { false }).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.map { it.code.id } shouldBe listOf("QL-CFG-030")
        val snapshot = checkNotNull(result.snapshot)
        plain(snapshot.find("things", "box")!!.tree) shouldBe mapOf("name" to "box")
        snapshot.of("things").map { it.id } shouldBe listOf("box", "other")
    }

    @Test
    fun `a file that is not a map — QL-CFG-021 with the position`(
        @TempDir root: Path,
    ) {
        root.content("things/list.yml", "- a")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-021", file = "things/list.yml", line = 1, column = 1)
    }

    @Test
    fun `a category without a schema — compiled without checks`(
        @TempDir root: Path,
    ) {
        root.content("things/box.yml", "what: ever")

        val result = ContentCompiler(SchemaRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        plain(checkNotNull(result.snapshot).find("things", "box")!!.tree) shouldBe mapOf("what" to "ever")
    }

    @Test
    fun `the constants of the consumer — replace a reference without a parameter`(
        @TempDir root: Path,
    ) {
        root.content("things/box.yml", "name: box\nlock: \${every}")

        val constants = mapOf("every" to ScalarNode("2m", ScalarType.STRING, SourcePos("config.yml", 1, 1)))
        val result = ContentCompiler(thingsRegistry(), constants).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        plain(result.snapshot!!.find("things", "box")!!.tree["lock"]) shouldBe "2m"
    }

    @Test
    fun `an extra layer of the consumer — applied after the file`(
        @TempDir root: Path,
    ) {
        root.content("things/box.yml", "name: box\nsize: 3")

        val result =
            ContentCompiler(thingsRegistry(), extraLayers = { _, _ -> listOf(yaml("size: 5")) })
                .compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        plain(result.snapshot!!.find("things", "box")!!.tree["size"]) shouldBe "5"
    }

    @Test
    fun `an empty file — no object, no diagnostic`(
        @TempDir root: Path,
    ) {
        root.content("things/empty.yml", "")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        result.snapshot!!.objects shouldBe emptyList()
    }

    @Test
    @Tag("R-CFG-07")
    fun `an empty key — an unknown key diagnostic, never an exception`(
        @TempDir root: Path,
    ) {
        root.content(
            "things/box.yml",
            """
            "": 1
            name: box
            """.trimIndent(),
        )

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveDiagnostic("QL-CFG-020", file = "things/box.yml", line = 1, column = 1)
        plain(result.snapshot!!.find("things", "box")!!.tree["name"]) shouldBe "box"
    }

    @Test
    fun `a pack patch of a file of another pack — applied by priority`(
        @TempDir root: Path,
    ) {
        root.content("packs/one/pack.yml", "id: one\npriority: 1")
        root.content("packs/one/things/frost.yml", "name: frost\nsize: 10")
        root.content("packs/two/pack.yml", "id: two\npriority: 5")
        root.content("packs/two/patches/one/things/frost.yml", "size: \"+5\"")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        plain(result.snapshot!!.find("things", "one:frost")!!.tree["size"]) shouldBe "15"
        checkNotNull(result.snapshot).find("things", "two:frost") shouldBe null
    }

    @Test
    @Tag("R-CFG-09")
    @Tag("R-CFG-12")
    fun `a patch in a hidden folder, such as a migration backup, is not applied`(
        @TempDir root: Path,
    ) {
        root.content("packs/one/pack.yml", "id: one")
        root.content("packs/one/things/frost.yml", "name: frost\nsize: 10")
        root.content("packs/one/patches/things/.backup/stamp/frost.yml", "size: \"+5\"")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.diagnostics.shouldHaveNoDiagnostics()
        plain(result.snapshot!!.find("things", "one:frost")!!.tree["size"]) shouldBe "10"
    }

    @Test
    fun `a patch that is not a map — QL-CFG-021 and the patch is not applied`(
        @TempDir root: Path,
    ) {
        root.content("packs/one/pack.yml", "id: one")
        root.content("packs/one/things/frost.yml", "name: frost")
        root.content("packs/one/patches/things/frost.yml", "- a")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-021", file = "packs/one/patches/things/frost.yml")
    }

    @Test
    fun `a patch that is not YAML — QL-CFG-001 and the patch is not applied`(
        @TempDir root: Path,
    ) {
        root.content("packs/one/pack.yml", "id: one")
        root.content("packs/one/things/frost.yml", "name: frost")
        root.content("packs/one/patches/things/frost.yml", "a: [1, }")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "packs/one/patches/things/frost.yml")
    }

    @Test
    @Tag("R-CFG-09")
    fun `a pack patch that matches no file — QL-CFG-042 at the patch`(
        @TempDir root: Path,
    ) {
        root.content("packs/one/pack.yml", "id: one")
        root.content("packs/one/things/frost.yml", "name: frost")
        root.content("packs/one/patches/things/ghost.yml", "size: 3")

        val result = ContentCompiler(thingsRegistry()).compile(ContentSource(root, THINGS_CATEGORIES))

        result.snapshot shouldBe null
        result.diagnostics.shouldHaveDiagnostic("QL-CFG-042", file = "packs/one/patches/things/ghost.yml")
        result.diagnostics.size shouldBe 1
    }

    @Test
    fun `the same file compiled twice — the same tree, the snapshot stays unchanged`(
        @TempDir root: Path,
    ) {
        root.content("things/box.yml", "name: box")

        val compiler = ContentCompiler(thingsRegistry())
        val first = checkNotNull(compiler.compile(ContentSource(root, THINGS_CATEGORIES)).snapshot)
        val second = checkNotNull(compiler.compile(ContentSource(root, THINGS_CATEGORIES)).snapshot)

        second.objects shouldBe first.objects
        plain(second.find("things", "box")!!.tree) shouldBe mapOf("name" to "box")
    }
}
