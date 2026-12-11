package dev.roxandi.quill.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

// The codes of a consumer, reported into the library's sink.
private enum class DemoCode(
    override val id: String,
    override val severity: Severity,
) : Code {
    MISSING_REF("MN-REF-001", Severity.ERROR),
    STYLE("MN-LINT-001", Severity.WARNING),
}

@Tag("R-CFG-16")
class ConsumerChecksTest {
    @TempDir
    lateinit var root: Path

    private fun source(vararg files: Pair<String, String>): ContentSource {
        files.forEach { (path, text) ->
            root.resolve(path).also {
                it.parent.createDirectories()
                it.writeText(text)
            }
        }
        return ContentSource(root, listOf(Category("things", "things")))
    }

    // Every `link:` must name another thing.
    private val links: (ContentSnapshot, DiagnosticSink) -> Unit = { snapshot, sink ->
        snapshot.of("things").forEach { thing ->
            val link = thing.tree["link"] as? ScalarNode ?: return@forEach
            if (snapshot.find("things", link.value) == null) {
                sink.report(Diagnostic(DemoCode.MISSING_REF, "no thing ${link.value}", link.pos))
            }
        }
    }

    @Test
    fun `a consumer error keeps the snapshot back, with its own code and position`() {
        val result = ContentCompiler(SchemaRegistry(), checks = links).compile(source("things/a.yml" to "link: b\n"))

        result.snapshot shouldBe null
        val diagnostic = result.diagnostics.single()
        diagnostic.code shouldBe DemoCode.MISSING_REF
        diagnostic.code.id shouldBe "MN-REF-001"
        diagnostic.pos.file shouldBe "things/a.yml"
        diagnostic.pos.line shouldBe 1
    }

    @Test
    fun `a consumer warning or no finding — the snapshot is returned`() {
        val warn: (ContentSnapshot, DiagnosticSink) -> Unit = { _, sink ->
            sink.report(Diagnostic(DemoCode.STYLE, "style", SourcePos("things/a.yml", 1, 1)))
        }
        val files = arrayOf("things/a.yml" to "link: b\n", "things/b.yml" to "name: b\n")

        ContentCompiler(SchemaRegistry(), checks = links).compile(source(*files)).snapshot.shouldNotBeNull()
        val warned = ContentCompiler(SchemaRegistry(), checks = warn).compile(source(*files))
        warned.snapshot.shouldNotBeNull()
        warned.diagnostics.map { it.code } shouldBe listOf(DemoCode.STYLE)
    }

    @Test
    fun `content with an error of the library — the checks do not run`() {
        var ran = false
        val result =
            ContentCompiler(SchemaRegistry(), checks = { _, _ -> ran = true })
                .compile(source("things/a.yml" to "id: other\n"))

        result.snapshot shouldBe null
        ran shouldBe false
    }

    @Test
    fun `a consumer code under QL- — refused`() {
        val fake =
            object : Code {
                override val id = "QL-CFG-999"
                override val severity = Severity.ERROR
            }
        shouldThrow<IllegalArgumentException> { Diagnostic(fake, "x", SourcePos("a.yml", 1, 1)) }
    }
}
