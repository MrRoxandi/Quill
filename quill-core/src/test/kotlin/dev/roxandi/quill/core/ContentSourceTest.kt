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

private val THINGS = listOf(Category("things", "things"))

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
        source.packs shouldBe listOf(PackInfo("demo", 10))
        source.files.map { it.id } shouldBe listOf("box", "templates/base", "demo:crate")
        source.files.map { it.path } shouldBe
            listOf("things/box.yml", "things/templates/base.yml", "packs/demo/things/crate.yml")
        source.find("things", "templates/base")!!.pack shouldBe null
        source.find("things", "demo:crate")!!.pack shouldBe "demo"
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
        val diagnostic = source.sink.diagnostics.shouldHaveDiagnostic("QL-CFG-040", line = 2, column = 1)
        diagnostic.pos.file shouldBe "packs/lost/pack.yml"
        diagnostic.message shouldBe
            """the content pack "lost" requires "gone" and "ghost", which is not loaded"""
        diagnostic.hint shouldBe "install the required content packs or remove them from requires"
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

        source.packs shouldBe listOf(PackInfo("winter"))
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
        source.packs shouldBe listOf(PackInfo("alpha", 1), PackInfo("zeta", 1), PackInfo("top", 5))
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
    fun `an empty pack yml gives a pack with the defaults`(
        @TempDir root: Path,
    ) {
        root.file("packs/plain/pack.yml", "")
        root.file("packs/plain/things/a.yml", "a: 1")

        val source = ContentSource(root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.packs shouldBe listOf(PackInfo("plain"))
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
    fun `the examples load as one content source without diagnostics`() {
        val source = ContentSource(FixtureLoader.root, THINGS)

        source.sink.diagnostics.shouldHaveNoDiagnostics()
        source.packs shouldBe listOf(PackInfo("demo", 10))
        source.files.map { it.id } shouldBe
            listOf("box", "templates/base", "templates/loud", "values", "demo:crate")
    }
}
