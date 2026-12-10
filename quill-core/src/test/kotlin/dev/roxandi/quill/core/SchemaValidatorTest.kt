package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-SCM-01")
@Tag("R-SCM-02")
class SchemaValidatorTest {
    /** One row of the table of values: the schema of the key, a value it takes and a value it refuses. */
    private data class Case(
        val type: SchemaScope.() -> SchemaType,
        val good: String,
        val bad: String,
        val code: String = "QL-CFG-021",
    )

    @Test
    fun `an unknown key — a warning with the closest known key`() {
        val (tree, found) = thingsRegistry().check("name: box\nsise: 3")

        val diagnostic = found.single()
        diagnostic.code shouldBe DiagnosticCode.UNKNOWN_KEY
        diagnostic.severity shouldBe Severity.WARNING
        diagnostic.message shouldBe "unknown key \"sise\""
        diagnostic.hint shouldBe "did you mean \"size\"?"
        diagnostic.pos shouldBe SourcePos("test.yml", 2, 1)
        // A warning changes nothing.
        plain(tree) shouldBe mapOf("name" to "box", "sise" to "3")
    }

    @Test
    fun `an unknown key far from every known one — no hint`() {
        val (_, found) = thingsRegistry().check("something_else: 1")

        found.single().hint shouldBe null
    }

    @Test
    fun `a hint — only within two changes`() {
        closestMatch("sise", listOf("size")) shouldBe "size"
        closestMatch("seze", listOf("size")) shouldBe "size"
        closestMatch("s", listOf("size")) shouldBe null
        closestMatch("x".repeat(100_000), listOf("size")) shouldBe null
        closestMatch("abcd", listOf("vwxyz")) shouldBe null
    }

    @Test
    fun `a wrong type — an error at the value, which stays in the tree`() {
        val (tree, found) = thingsRegistry().check("name: box\nsize: 5.5\nlock: fast")

        found.map { it.code.id } shouldBe listOf("QL-CFG-021", "QL-CFG-021")
        found.first().pos shouldBe SourcePos("test.yml", 2, 7)
        plain(tree) shouldBe mapOf("name" to "box", "size" to "5.5", "lock" to "fast")
    }

    @Test
    fun `a missing required key — an error at the section, after the merge`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("name", text(), required = true)
                    key("size", int(1..6))
                }
            }

        val (_, found) = registry.check("size: 3")

        val diagnostic = found.single()
        diagnostic.code shouldBe DiagnosticCode.REQUIRED_KEY
        diagnostic.message shouldBe "missing key \"name\""
        diagnostic.hint shouldBe "set it in the file or in a template it extends"
        diagnostic.pos shouldBe SourcePos("test.yml", 1, 1)
    }

    @Test
    fun `a default — fills the key the file does not write`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("rows", int(1..6), default = 3)
                    key("tags", list(text()), default = listOf("a", "b"))
                }
            }

        val (tree, found) = registry.check("{}")

        found.shouldHaveNoDiagnostics()
        plain(tree) shouldBe mapOf("rows" to "3", "tags" to listOf("a", "b"))
    }

    @Test
    fun `a key of an absent feature — a warning and the key is off`() {
        val (tree, found) = thingsRegistry { false }.check("name: box\nflag: on")

        val diagnostic = found.single()
        diagnostic.code shouldBe DiagnosticCode.FEATURE_UNAVAILABLE
        diagnostic.severity shouldBe Severity.WARNING
        diagnostic.message shouldBe "worldguard is required"
        diagnostic.pos shouldBe SourcePos("test.yml", 2, 1)
        plain(tree) shouldBe mapOf("name" to "box")
    }

    @Test
    fun `a feature that is installed — nothing is dropped`() {
        val (tree, found) = thingsRegistry { it == "worldguard" }.check("name: box\nflag: on")

        found.shouldHaveNoDiagnostics()
        plain(tree) shouldBe mapOf("name" to "box", "flag" to "on")
    }

    @Test
    fun `a section whose required key is off — the whole section is off`() {
        val registry =
            SchemaRegistry(hasFeature = { false }).apply {
                schema("things") {
                    key("nested") {
                        key("only", text(), required = true, requiresFeature = "worldguard")
                    }
                }
            }

        val (tree, found) = registry.check("nested: { only: x }")

        found.map { it.code.id } shouldBe listOf("QL-CFG-030")
        plain(tree) shouldBe emptyMap<String, Any>()
    }

    @Test
    fun `a required key whose feature is absent — no error of a missing key either`() {
        val registry =
            SchemaRegistry(hasFeature = { false }).apply {
                schema("things") { key("flag", text(), required = true, requiresFeature = "worldguard") }
            }

        val (_, found) = registry.check("{}")

        found shouldBe emptyList()
    }

    @Test
    fun `every value type — accepts its example and refuses another`() {
        val cases =
            listOf(
                Case({ text() }, "5", "[a]"),
                Case({ bool() }, "true", "yes"),
                Case({ int() }, "5", "5.5"),
                Case({ int(1..6) }, "3", "7"),
                Case({ decimal() }, "0.5", "x"),
                Case({ duration() }, "0", "5"),
                Case({ rate() }, "4/h", "4"),
                Case({ ratio() }, "6/4b", "6/4"),
                Case({ numberRange() }, "0.85..1.15", "x"),
                Case({ durationRange() }, "20s..40s", "30s"),
                Case({ distribution() }, "normal(1.0, 0.1)", "normal"),
                Case({ chance() }, "5%", "2"),
                Case({ id() }, "minecraft:saddle", "#x"),
                Case({ tag() }, "\"#grain\"", "grain"),
                Case({ color() }, "\"#ff9f1a\"", "nope"),
                Case({ time() }, "18:00", "25:00"),
                Case({ dayOfWeek() }, "SAT", "FRIYAY"),
                Case({ cron() }, "0 18 * * FRI", "x", "QL-CFG-024"),
                Case({ timeWindow() }, "18:00-23:30", "18:00"),
                Case({ choice("eggs", "live") }, "eggs", "egg"),
                Case({ list(int()) }, "[1, 2]", "{ a: 1 }"),
                Case({ map(int()) }, "{ a: 1 }", "[1]"),
                Case({ any() }, "{ whatever: [1] }", ""),
            )

        cases.forEach { (type, good, bad, code) ->
            val registry = oneKey(type)
            val (_, accepted) = registry.check("key: $good")
            accepted.shouldHaveNoDiagnostics()
            if (bad.isNotEmpty()) {
                registry.check("key: $bad").second.map { it.code.id } shouldBe listOf(code)
            }
        }
        oneKey { text() }.check("key: ~").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
    }

    @Test
    fun `a choice and a union — name what is expected`() {
        val (_, refused) = oneKey { choice("eggs", "live") }.check("key: egg")

        refused.single().message shouldBe "expected one of eggs, live, got \"egg\""
        refused.single().hint shouldBe "did you mean \"eggs\"?"
    }

    @Test
    fun `a union of a value and a section — takes either, refuses both else`() {
        val registry =
            SchemaRegistry(values = valueRegistry()).apply {
                schema("things") {
                    key("key", anyOf(duration(), section { key("male", duration()) }))
                }
            }

        registry.check("key: 1d").second.shouldHaveNoDiagnostics()
        registry.check("key: { male: 30s }").second.shouldHaveNoDiagnostics()
        registry.check("key: [1d]").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
        // The only option of this shape explains its own mistake.
        registry.check("key: { female: 30s }").second.map { it.code.id } shouldBe listOf("QL-CFG-020")
    }

    @Test
    fun `a union of two sections — the one that accepts without an error wins`() {
        val registry =
            SchemaRegistry(values = valueRegistry()).apply {
                schema("things") {
                    key(
                        "key",
                        anyOf(
                            section { key("a", int(), required = true) },
                            section {
                                key("a", int())
                                key("b", int())
                            },
                        ),
                    )
                }
            }

        registry.check("key: { b: 3 }").second.shouldHaveNoDiagnostics()
        // Both take this shape, and both refuse the value inside it.
        registry.check("key: { a: x }").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
    }

    @Test
    fun `a union of every shape — each option is asked what it takes`() {
        val registry =
            SchemaRegistry(values = valueRegistry()).apply {
                schema("things") {
                    key(
                        "key",
                        anyOf(
                            anyOf(int(), text()),
                            any(),
                            list(int()),
                            map(int()),
                            handlers(THING_EVENTS),
                            choice("a", "b"),
                        ),
                    )
                }
            }

        listOf("3", "text", "[1]", "{ a: 1 }", "{ start: [x] }").forEach { value ->
            registry.check("key: $value").second.shouldHaveNoDiagnostics()
        }
    }

    @Test
    fun `a choice without a value — QL-CFG-021 without a hint`() {
        val (_, found) = oneKey { choice("eggs", "live") }.check("key: ~")

        found.single().code shouldBe DiagnosticCode.VALUE_TYPE
        found.single().hint shouldBe null
    }

    @Test
    fun `a map of rules of an absent feature — the keys inside are off too`() {
        val registry =
            SchemaRegistry(hasFeature = { false }).apply {
                schema("things") {
                    key("rules", map(section { key("x", text(), required = true, requiresFeature = "worldguard") }))
                }
            }

        val (tree, found) = registry.check("rules: { a: { x: 1 } }")

        found.map { it.code.id } shouldBe listOf("QL-CFG-030")
        plain(tree) shouldBe mapOf("rules" to emptyMap<String, Any>())
    }

    @Test
    fun `an open key — takes keys and values of the author's choice`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") { open("params") }
            }

        val (tree, found) = registry.check("params: { a: 1, b: [2, { c: d }] }")

        found.shouldHaveNoDiagnostics()
        plain(tree) shouldBe mapOf("params" to mapOf("a" to "1", "b" to listOf("2", mapOf("c" to "d"))))
        registry.check("params: 3").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
    }

    @Test
    fun `an on block — a list of actions per event, a deleted one is allowed`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") { key("on", handlers(THING_EVENTS)) }
            }

        val (tree, found) = registry.check("on: { start: [a], 'tick{every=5s}': [b], finish: ~ }")

        found.shouldHaveNoDiagnostics()
        plain(tree) shouldBe
            mapOf("on" to mapOf("start" to listOf("a"), "tick{every=5s}" to listOf("b"), "finish" to null))
        registry.check("on: { start: a }").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
        registry.check("on: 3").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
    }

    @Test
    fun `a nested section — checked by its own keys`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("meta") {
                        key("shape", choice("square", "circle"), required = true)
                    }
                }
            }

        registry.check("meta: { shape: circle }").second.shouldHaveNoDiagnostics()
        registry.check("meta: { colour: red }").second.map { it.code.id } shouldBe
            listOf("QL-CFG-020", "QL-CFG-022")
        registry.check("meta: 3").second.map { it.code.id } shouldBe listOf("QL-CFG-021")
    }

    @Test
    fun `the keys a file says about itself — never unknown`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") { key("name", text()) }
            }

        val (_, found) =
            registry.check(
                """
                id: box
                abstract: true
                extends: [a, b]
                params: { x: 1 }
                config-version: 1
                name: box
                """,
            )

        found.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a default that its type does not accept — refused at registration, naming the key`() {
        val registry = SchemaRegistry(values = valueRegistry())

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                registry.schema("things") { key("size", int(1..6), default = 99) }
            }
        failure.message shouldContain "\"size\""
        failure.message shouldContain "from 1 to 6"
        assertThrows(IllegalArgumentException::class.java) {
            registry.schema("things") { key("color", choice("red", "blue"), default = "green") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.schema("things") { key("lock", duration(), default = "soon") }
        }
        // A default that the type takes is accepted, and it fills the tree of a file that leaves the key out.
        val accepted = SchemaRegistry(values = valueRegistry())
        accepted.schema("things") { key("rows", int(1..6), default = 3) }
        plain(accepted.check("name: box").first["rows"]) shouldBe "3"
    }

    @Test
    @Tag("R-SCM-03")
    fun `a section registered twice and a key declared twice — refused`() {
        val registry = SchemaRegistry().apply { schema("things") { key("name", text()) } }

        assertThrows(IllegalArgumentException::class.java) { registry.schema("things") { key("size", int()) } }
        assertThrows(IllegalArgumentException::class.java) {
            registry.extend("things") { key("name", text()) }
        }
        assertThrows(IllegalArgumentException::class.java) { registry.extend("other") { key("x", text()) } }
        assertThrows(IllegalArgumentException::class.java) {
            registry.extend("things") {
                key("a", text())
                key("a", text())
            }
        }
    }

    @Test
    @Tag("R-SCM-03")
    fun `an extended section — takes keys of the module`() {
        val registry = SchemaRegistry().apply { schema("things") { key("name", text()) } }

        registry.extend("things") { key("size", int(1..6)) }
        registry.check("name: box\nsize: 3").second.shouldHaveNoDiagnostics()
        registry.names shouldBe setOf("things")
        assertNull(registry.section("drops"))
    }
}
