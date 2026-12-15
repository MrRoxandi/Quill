package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private val THINGS = listOf(Category("things", "things"))

/** The packs without their parsed `pack.yml`, which carries positions. */
private fun ContentSource.plainPacks() = packs.map { it.copy(root = null) }

private fun Path.file(
    path: String,
    text: String,
): Path =
    resolve(path).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

@Tag("R-CFG-02")
@Tag("R-CFG-03")
class ContentSourceTest {
    @Test
    fun `the id is the path without the extension, with the prefix of the pack`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")
        root.file("things/templates/base.yml", "a: 1")
        root.file("packs/demo/pack.yml", "id: demo\npriority: 10\nrequires: []")
        root.file("packs/demo/things/crate.yml", "a: 1")
        // Folders that no category names are not content, so patches stay for the compiler.
        root.file("packs/demo/patches/things/box.yml", "size: \"+5\"")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.sink.hasErrors() shouldBe false
        source.plainPacks() shouldBe listOf(PackInfo("demo", 10))
        source.files.map { it.id } shouldBe listOf("box", "templates/base", "demo:crate")
        source.files.map { it.path } shouldBe
            listOf("things/box.yml", "things/templates/base.yml", "packs/demo/things/crate.yml")
        source.find("things", "templates/base")!!.pack shouldBe null
        source.find("things", "demo:crate")!!.pack shouldBe "demo"
    }

    @Test
    fun `a namespaced id in the root is accepted only when the category allows it and the path matches`(
        @TempDir root: Path,
    ) {
        root.file("things/crate.yml", "id: demo:crate")
        root.file("things/box.yml", "id: demo:other")
        root.file("things/Upper.yml", "id: Demo:Upper")
        root.file("things/plain.yml", "a: 1")
        root.file("packs/p/pack.yml", "id: p")
        root.file("packs/p/things/pot.yml", "id: demo:pot")

        val open = ContentSource(root, listOf(Category("things", "things", namespacedIds = true)))

        open.files.map { it.id } shouldBe listOf("demo:crate", "plain")
        open.find("things", "demo:crate")!!.pack shouldBe null
        open.sink.diagnostics.count { it.code.id == "QL-CFG-002" } shouldBe 3

        val closed = ContentSource(root, THINGS)
        closed.files.map { it.id } shouldBe listOf("plain")
    }

    @Test
    fun `an id that differs from the path is QL-CFG-002 at the value`(
        @TempDir root: Path,
    ) {
        root.file("things/horse.yml", "a: 1\nid: cow")
        root.file("things/pony.yml", "id: pony")
        root.file("packs/demo/pack.yml", "id: demo")
        root.file("packs/demo/things/drake.yml", "id: demo:drake")
        root.file("packs/demo/things/cow.yml", "id: horse")

        val source = ContentSource(root, THINGS)

        source.files.map { it.id } shouldBe listOf("pony", "demo:drake")
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-002", line = 2, column = 5)
        diagnostic.pos.file shouldBe "things/horse.yml"
        diagnostic.severity shouldBe Severity.ERROR
        diagnostic.message shouldBe "id must match the file path: horse"
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-002", file = "packs/demo/things/cow.yml")
        source.sink.hasErrors() shouldBe true
    }

    @Test
    fun `a reference without a prefix is looked up in its own pack, then in the root`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")
        root.file("things/only_root.yml", "a: 1")
        root.file("packs/winter/pack.yml", "id: winter")
        root.file("packs/winter/things/frost.yml", "a: 1")
        root.file("packs/summer/pack.yml", "id: summer")
        root.file("packs/summer/things/frost.yml", "a: 1")
        root.file("packs/summer/things/box.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.find("things", "frost", pack = "winter")!!.id shouldBe "winter:frost"
        source.find("things", "frost", pack = "summer")!!.id shouldBe "summer:frost"
        // Not in the own pack, so the root answers.
        source.find("things", "only_root", pack = "winter")!!.id shouldBe "only_root"
        source.find("things", "box", pack = "summer")!!.id shouldBe "summer:box"
        source.find("things", "box", pack = "winter")!!.id shouldBe "box"
        // A prefix names one pack and is never looked up in the root.
        source.find("things", "winter:frost")!!.path shouldBe "packs/winter/things/frost.yml"
        source.find("things", "summer:only_root") shouldBe null
        source.find("things", "missing") shouldBe null
    }

    @Test
    fun `a pack whose requires is not satisfied is QL-CFG-040 and its files are not loaded`(
        @TempDir root: Path,
    ) {
        root.file("packs/one/pack.yml", "id: one\nrequires: [two]")
        root.file("packs/one/things/a.yml", "a: 1")
        root.file("packs/two/pack.yml", "id: two")
        root.file("packs/two/things/b.yml", "a: 1")
        root.file("packs/lost/pack.yml", "id: lost\nrequires: [gone, ghost]")
        root.file("packs/lost/things/c.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.packs.map { it.id } shouldBe listOf("one", "two")
        source.files.map { it.id } shouldBe listOf("one:a", "two:b")
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-040", line = 2, column = 12)
        diagnostic.pos.file shouldBe "packs/lost/pack.yml"
        diagnostic.message shouldBe """the content pack "lost" requires the pack "gone", which is not loaded"""
        diagnostic.hint shouldBe "install what the pack requires in a version in its range, or remove it from requires"
        source.sink.diagnostics
            .shouldHaveDiagnostic("QL-CFG-040", line = 2, column = 18)
            .message shouldBe """the content pack "lost" requires the pack "ghost", which is not loaded"""
    }

    @Test
    fun `a second pack with a used id is QL-CFG-041 and its files are not loaded`(
        @TempDir root: Path,
    ) {
        root.file("packs/one/pack.yml", "id: winter")
        root.file("packs/one/things/frost.yml", "a: 1")
        root.file("packs/two/pack.yml", "id: winter")
        root.file("packs/two/things/frost.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.plainPacks() shouldBe listOf(PackInfo("winter"))
        source.packFolders.keys shouldBe setOf("winter")
        source.files.map { it.path } shouldBe listOf("packs/one/things/frost.yml")
        source.sink.diagnostics.size shouldBe 1
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/two/pack.yml")
    }

    @Test
    fun `a file that cannot be read is QL-CFG-001 at its path, not an exception`(
        @TempDir root: Path,
    ) {
        // A directory has no text to read; the same error comes from a file deleted or locked after the walk.
        val dir = root.resolve("folder.yml").createDirectories()
        val sink = DiagnosticSink()

        readOrReport(dir, "things/folder.yml", sink) shouldBe null
        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "things/folder.yml", line = 1, column = 1)
    }

    @Test
    fun `packs are ordered by priority, then by id, and a missing pack yml is skipped`(
        @TempDir root: Path,
    ) {
        root.file("packs/zeta/pack.yml", "priority: 1")
        root.file("packs/alpha/pack.yml", "id: alpha\npriority: 1")
        root.file("packs/top/pack.yml", "id: top\npriority: 5")
        root.file("packs/silent/things/a.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.plainPacks() shouldBe listOf(PackInfo("alpha", 1), PackInfo("zeta", 1), PackInfo("top", 5))
        source.files shouldBe emptyList()
    }

    @Test
    fun `an invalid pack yml is QL-CFG-041 and the pack is not loaded`(
        @TempDir root: Path,
    ) {
        root.file("packs/high/pack.yml", "priority: high")
        root.file("packs/scalar/pack.yml", "requires: two")
        root.file("packs/list/pack.yml", "- a")
        root.file("packs/arrayid/pack.yml", "id: [demo]")
        root.file("packs/nested/pack.yml", "requires: [two, [three]]")
        root.file("packs/high/things/a.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.packs shouldBe emptyList()
        source.files shouldBe emptyList()
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/high/pack.yml")
        diagnostic.message shouldBe "priority of a pack must be a whole number"
        diagnostic.pos.line shouldBe 1
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/scalar/pack.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/list/pack.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/arrayid/pack.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/nested/pack.yml")
    }

    @Test
    fun `version, authors and keys of the consumer are read from pack yml`(
        @TempDir root: Path,
    ) {
        root.file(
            "packs/dragons/pack.yml",
            """
            id: dragons
            version: 1.2.0
            authors: [Roxandi, Ann]
            requires:
              engine: ">=0.4"
              models: "*"
              packs: { base: ">=1.0 <2" }
            assets: { models: models/ }
            priority: 10
            """.trimIndent(),
        )
        root.file("packs/base/pack.yml", "version: 1.4")

        val source = ContentSource(root, THINGS, dependencies = mapOf("engine" to "0.4.2-SNAPSHOT", "models" to null))

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        val pack = source.packs.last()
        pack.copy(root = null) shouldBe PackInfo("dragons", 10, listOf("base"), "1.2.0", listOf("Roxandi", "Ann"))
        (pack.root!!["assets"] as MapNode)["models"] shouldBe
            ScalarNode("models/", ScalarType.STRING, SourcePos("packs/dragons/pack.yml", 8, 19))
        source.packs.first().version shouldBe "1.4"
    }

    @Test
    fun `a requirement out of its range or not available is QL-CFG-040 at the requirement`(
        @TempDir root: Path,
    ) {
        root.file("packs/base/pack.yml", "version: 1.4")
        root.file("packs/bare/pack.yml", "")
        root.file("packs/newer/pack.yml", "requires: { packs: { base: \">=2\" } }")
        root.file("packs/versioned/pack.yml", "requires: { packs: { bare: \">1\" } }")
        root.file(
            "packs/engine/pack.yml",
            """
            requires:
              engine: ">=1 <=1.5"
              models: =2
              sound: "*"
            """.trimIndent(),
        )
        root.file("packs/blind/pack.yml", "requires: { models: \"1\" }")
        root.file("packs/fine/pack.yml", """requires: { packs: { base: "1.4.0" }, engine: "<2 >1.0", sound: "*" }""")
        root.file("packs/fine/things/a.yml", "a: 1")
        root.file("packs/engine/things/a.yml", "a: 1")

        val dependencies = mapOf("engine" to "1.5.0", "models" to "dev", "sound" to null)
        val source = ContentSource(root, THINGS, dependencies = dependencies)

        source.packs.map { it.id } shouldBe listOf("bare", "base", "fine")
        source.files.map { it.id } shouldBe listOf("fine:a")
        source.sink.diagnostics
            .codes()
            .toSet() shouldBe setOf("QL-CFG-040")
        source.sink.diagnostics.associate { "${it.pos}" to it.message } shouldBe
            mapOf(
                "packs/blind/pack.yml:1:13" to
                    """the content pack "blind" requires "models" 1, but its version is dev""",
                "packs/engine/pack.yml:3:3" to
                    """the content pack "engine" requires "models" =2, but its version is dev""",
                "packs/newer/pack.yml:1:22" to
                    """the content pack "newer" requires the pack "base" >=2, but its version is 1.4""",
                "packs/versioned/pack.yml:1:22" to
                    """the content pack "versioned" requires the pack "bare" >1, which has no version""",
            )
    }

    @Test
    fun `a dependency the consumer does not have is QL-CFG-040`(
        @TempDir root: Path,
    ) {
        root.file("packs/one/pack.yml", "requires: { engine: \"*\" }")

        val source = ContentSource(root, THINGS)

        source.packs shouldBe emptyList()
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-040", line = 1, column = 13)
        diagnostic.message shouldBe """the content pack "one" requires "engine", which is not available"""
    }

    @Test
    fun `a bad version, authors list or range is QL-CFG-041 at the value`(
        @TempDir root: Path,
    ) {
        val cases =
            mapOf(
                "version: 1.2-beta" to Triple(1, 10, "version of a pack must be a dotted version such as 1.2.0"),
                "version: [1]" to Triple(1, 10, "version of a pack must be a dotted version such as 1.2.0"),
                "authors: Ann" to Triple(1, 10, "authors of a pack must be a list of names"),
                "authors: [Ann, [Bob]]" to Triple(1, 16, "authors of a pack must be a list of names"),
                "requires: { engine: \">= 1\" }" to Triple(1, 21, "not a version range: >= 1"),
                "requires: { engine: \"\" }" to Triple(1, 21, "not a version range: "),
                "requires: { engine: \"^1\" }" to Triple(1, 21, "not a version range: ^1"),
                "requires: { engine: ~ }" to
                    Triple(1, 21, """a requirement takes a version range such as ">=1.0" or "*""""),
                "requires: { packs: [a] }" to
                    Triple(1, 20, "requires.packs must be a map of pack ids to version ranges"),
                "requires: { packs: { a: \"1..2\" } }" to Triple(1, 25, "not a version range: 1..2"),
            )
        cases.keys.forEachIndexed { index, text -> root.file("packs/p$index/pack.yml", text) }

        val source = ContentSource(root, THINGS)

        source.packs shouldBe emptyList()
        cases.values.forEachIndexed { index, (line, column, message) ->
            val diagnostic =
                source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", line, column, "packs/p$index/pack.yml")
            diagnostic.message shouldBe message
            diagnostic.hint shouldBe "write pack.yml as a mapping with id, priority, version, authors and requires"
        }
    }

    @Test
    fun `an empty pack yml gives a pack with the defaults`(
        @TempDir root: Path,
    ) {
        root.file("packs/plain/pack.yml", "")
        root.file("packs/plain/things/a.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.packs shouldBe listOf(PackInfo("plain"))
        source.packs.single().root shouldBe null
        source.files.map { it.id } shouldBe listOf("plain:a")
    }

    @Test
    fun `a broken file is reported with its path and kept without a tree`(
        @TempDir root: Path,
    ) {
        root.file("things/bad.yml", "a: [1, }")
        root.file("packs/broken/pack.yml", "id: [")

        val source = ContentSource(root, THINGS)

        source.find("things", "bad")!!.root shouldBe null
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "things/bad.yml")
        diagnostic.pos.line shouldBe 1
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "packs/broken/pack.yml")
        source.packs shouldBe emptyList()
    }

    @Test
    fun `a category without its folder is empty`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")

        val source = ContentSource(root, THINGS + Category("drops", "drops"))

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.files.map { it.id } shouldBe listOf("box")
    }

    @Test
    @Tag("R-CFG-12")
    fun `a migration backup inside a category folder is not content`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")
        // ConfigMigration keeps the old text in .backup/<stamp>/ beside the file it rewrote.
        root.file("things/.backup/2026-12-11_09-00/box.yml", "a: 0")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.files.map { it.path } shouldBe listOf("things/box.yml")
    }

    @Test
    fun `a folder that cannot be listed is QL-CFG-001 and skipped, the other categories still load`(
        @TempDir root: Path,
    ) {
        // Removing the permissions works on POSIX only, and a user that reads anything (root) cannot be denied.
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
        root.file("things/box.yml", "a: 1")
        root.file("drops/crate.yml", "a: 1")
        val locked = root.resolve("things")
        Files.setPosixFilePermissions(locked, emptySet())
        try {
            assumeFalse(Files.isReadable(locked))

            val source = ContentSource(root, listOf(Category("things", "things"), Category("drops", "drops")))

            source.files.map { it.id } shouldBe listOf("crate")
            source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "things")
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test
    fun `two files of one category with one id — the later is QL-CFG-003 and left out`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")
        root.file("more/box.yml", "a: 2")

        val source = ContentSource(root, listOf(Category("things", "things"), Category("things", "more")))

        source.files.map { it.path } shouldBe listOf("things/box.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-003", file = "more/box.yml")
        source.sink.hasErrors() shouldBe true
    }

    @Test
    @Tag("R-CFG-09")
    fun `files of packs follow the order of the packs, by priority then id`(
        @TempDir root: Path,
    ) {
        root.file("things/box.yml", "a: 1")
        root.file("packs/a/pack.yml", "id: a\npriority: 10")
        root.file("packs/a/things/x.yml", "a: 1")
        root.file("packs/z/pack.yml", "id: z\npriority: 1")
        root.file("packs/z/things/y.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.files.map { it.path } shouldBe listOf("things/box.yml", "packs/z/things/y.yml", "packs/a/things/x.yml")
    }

    @Test
    fun `a pack id with other characters than letters, digits, underscore, dot or dash is QL-CFG-041`(
        @TempDir root: Path,
    ) {
        root.file("packs/colon/pack.yml", "id: a:b")
        root.file("packs/upper/pack.yml", "id: Winter")
        // Without an id the folder name is the id, so an empty pack.yml is checked too.
        root.file("packs/Big/pack.yml", "")
        root.file("packs/ok/pack.yml", "id: ok.1-b_2")

        val source = ContentSource(root, THINGS)

        source.plainPacks() shouldBe listOf(PackInfo("ok.1-b_2"))
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/colon/pack.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", file = "packs/upper/pack.yml")
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-041", line = 1, column = 1, file = "packs/Big/pack.yml")
    }

    @Test
    fun `an id that is not text is QL-CFG-002 and the file is left out`(
        @TempDir root: Path,
    ) {
        root.file("things/list.yml", "id: [list]\na: 1")

        val source = ContentSource(root, THINGS)

        source.files shouldBe emptyList()
        source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-002", file = "things/list.yml", line = 1, column = 5)
    }

    @Test
    fun `the examples load as one content source without diagnostics`() {
        val source = ContentSource(FixtureLoader.root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.plainPacks() shouldBe listOf(PackInfo("demo", 10))
        source.files.map { it.id } shouldBe
            listOf("box", "templates/base", "templates/loud", "values", "demo:crate")
    }
}
