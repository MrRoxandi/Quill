package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration

private const val FILE = "things/test.yml"

private fun lines(vararg lines: String) = lines.joinToString("\n")

@Tag("R-CFG-01")
class YamlLoaderTest {
    private fun root(text: String): RawNode {
        val result = YamlLoader.load(FILE, text)
        result.diagnostics.shouldHaveNoDiagnostics()
        return checkNotNull(result.root)
    }

    private fun map(text: String) = root(text) as MapNode

    private fun error(text: String): Diagnostic {
        val result = YamlLoader.load(FILE, text)
        result.root shouldBe null
        val diagnostic = result.diagnostics.single()
        diagnostic.code.id shouldBe "QL-CFG-001"
        diagnostic.severity shouldBe Severity.ERROR
        diagnostic.pos.file shouldBe FILE
        return diagnostic
    }

    private fun assertAt(
        line: Int,
        column: Int,
        diagnostic: Diagnostic,
    ) = diagnostic.pos shouldBe SourcePos(FILE, line, column)

    @Test
    fun `every example file loads without diagnostics`() {
        val files = FixtureLoader.all()
        check(files.size >= 7) { files.keys.toString() }
        files.forEach { (name, text) ->
            val result = YamlLoader.load(name, text)
            result.diagnostics.shouldHaveNoDiagnostics()
            check(result.root is MapNode) { name }
        }
    }

    @Test
    fun `on, yes, no and off are strings, core types are kept`() {
        val list =
            map("a: [on, yes, no, off, true, False, null, ~, 12, 0x1A, 1.5, 4/h, '1', \"true\"]")["a"] as ListNode

        val types = list.items.map { (it as ScalarNode).type }

        types shouldBe
            List(4) { ScalarType.STRING } +
            List(2) { ScalarType.BOOL } +
            List(2) { ScalarType.NULL } +
            List(2) { ScalarType.INT } +
            ScalarType.FLOAT +
            List(3) { ScalarType.STRING }
    }

    @Test
    fun `nodes and keys remember line and column`() {
        val node =
            map(
                """
                # comment
                id: horse
                body:
                  type: HORSE
                list:
                  - { name: "é😀", n: 1 }
                  -   second
                """.trimIndent(),
            )

        fun at(
            line: Int,
            column: Int,
        ) = SourcePos(FILE, line, column)
        node.pos shouldBe at(2, 1)
        node.entries
            .getValue("id")
            .key.pos shouldBe at(2, 1)
        node["id"]!!.pos shouldBe at(2, 5)
        val body = node["body"] as MapNode
        body.pos shouldBe at(4, 3)
        body["type"]!!.pos shouldBe at(4, 9)
        val list = node["list"] as ListNode
        list.pos shouldBe at(6, 3)
        val first = list.items[0] as MapNode
        first.pos shouldBe at(6, 5)
        // Columns count characters, not UTF-16 units.
        first.entries
            .getValue("n")
            .key.pos shouldBe at(6, 19)
        list.items[1].pos shouldBe at(7, 7)
        list.items[1].pos.toString() shouldBe "things/test.yml:7:7"
    }

    @Test
    fun `an empty file has no root and no diagnostics`() {
        listOf("", "  \n", "# only a comment\n").forEach {
            YamlLoader.load(FILE, it) shouldBe YamlResult(null, emptyList())
        }
    }

    @Test
    fun `a byte order mark is ignored`() {
        map("\uFEFFa: 1")
            .entries
            .getValue("a")
            .key.pos shouldBe SourcePos(FILE, 1, 1)
    }

    @Test
    fun `aliases share the node`() {
        val node = map(lines("a: &x [1]", "b: *x", "c: &s text", "d: *s"))

        node["a"] shouldBeSameInstanceAs node["b"]
        node["c"] shouldBeSameInstanceAs node["d"]
    }

    @Test
    fun `syntax errors point at the place`() {
        assertAt(2, 8, error("a: 1\nb: [1, }"))
        assertAt(1, 5, error("a: b: c"))
        error("a: \"open")
        error("a:\n\tb: 1")
        error("%YAML 99999999999999999999.1\n---\na: 1")
        error("""a: "\UFFFFFFFF" """)
        assertAt(2, 4, error("a: 1\nb: \u0007"))
        // The byte order mark does not take a column.
        assertAt(1, 4, error("\uFEFFa: \u0007"))
        assertAt(501, 6, error("key: value\n".repeat(500).replace("key", "k") + "k: 😀 \u0007"))
    }

    @Test
    fun `braces in plain text get a hint about quotes`() {
        val diagnostic = error("size: weighted{a: 3, b: 1}")

        diagnostic.hint!! shouldContain "quote"
        error("a: b: c").hint shouldBe null
    }

    @Test
    fun `constructs that configs cannot use are reported`() {
        assertAt(2, 1, error("a: 1\na: 2"))
        assertAt(1, 3, error("? [a]\n: 1"))
        assertAt(1, 4, error("a: !!java.io.File x"))
        assertAt(1, 4, error("a: !important [1]"))
        assertAt(1, 4, error("a: !x {b: 1}"))
        assertAt(2, 1, error("a: 1\n---\nb: 2"))
        assertAt(1, 4, error("a: *missing"))
        assertAt(1, 8, error("a: &x [*x]"))
        assertAt(2, 8, error("a: &x 1\nb: &x [*x]"))
    }

    @Test
    fun `deep nesting, alias bombs and huge files are rejected quickly`() {
        assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            error("[".repeat(200_000))
            error("- ".repeat(200_000) + "x")
            error("{a: ".repeat(200_000))

            val bomb =
                buildString {
                    appendLine("a0: &a0 [x, x, x, x, x, x, x, x, x, x]")
                    for (i in 1..9) appendLine("a$i: &a$i [" + List(10) { "*a${i - 1}" }.joinToString() + "]")
                }
            error(bomb).message shouldContain "nodes"

            // Each anchor is shallow, but the chain of aliases is not.
            val chain =
                buildString {
                    appendLine("a0: &a0 x")
                    for (i in 1..100) appendLine("a$i: &a$i [*a${i - 1}]")
                }
            error(chain).message shouldContain "nested"

            error("a: " + "x".repeat(4_000_000))
        }
        root("[".repeat(60) + "]".repeat(60))
    }

    @Test
    fun `no input makes the loader throw`() {
        val punctuation = """a : - [ ] { } &x *x ! " ' > | ? , # % \ << --- ... @ ` \x \u""".split(' ')
        val pieces = punctuation + listOf(" ", "\n", "\t", "\u0000", "\uD800")

        for (first in pieces) {
            for (second in pieces) {
                for (third in pieces) {
                    val result = YamlLoader.load(FILE, first + second + third)
                    check(result.root == null || result.diagnostics.isEmpty()) { first + second + third }
                }
            }
        }
    }
}
