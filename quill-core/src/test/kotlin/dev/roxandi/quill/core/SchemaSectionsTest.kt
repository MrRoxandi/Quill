package dev.roxandi.quill.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private fun registry(block: SchemaRegistry.() -> Unit): SchemaRegistry = SchemaRegistry().apply(block)

class SchemaSectionsTest {
    // A provider is a named section that may hold another provider, the shape of a recursive location source.
    private val providers =
        registry {
            define("provider") {
                key("type", choice("caller", "fixed", "random"), required = true)
                key("source", ref("provider"))
            }
            schema("things") {
                key("start", ref("provider"))
                key("end", ref("provider"))
            }
        }

    @Test
    @Tag("R-SCM-06")
    fun `a defined section — used by two keys and by itself, checked as the file goes`() {
        val (tree, found) =
            providers.check(
                """
                start: { type: random, source: { type: fixed, source: { type: caller } } }
                end: { type: fixed }
                """.trimIndent(),
            )

        found shouldBe emptyList()
        plain(tree["start"]) shouldBe
            mapOf("type" to "random", "source" to mapOf("type" to "fixed", "source" to mapOf("type" to "caller")))
    }

    @Test
    @Tag("R-SCM-06")
    fun `a defined section deep in the file — its own errors at their place`() {
        val (_, found) =
            providers.check(
                "start: { type: fixed, source: { type: nope } }\nend: { source: {type: caller} }",
            )

        found.map { it.code.id } shouldBe listOf("QL-CFG-021", "QL-CFG-022")
        found.first().pos.column shouldBe 39
    }

    @Test
    @Tag("R-SCM-06")
    fun `a reference to a section never defined — a setup error before any file`() {
        val broken = registry { schema("things") { key("start", ref("provder")) } }

        shouldThrow<IllegalStateException> { ContentCompiler(broken).compile(emptySource()) }
            .message
            .orEmpty() shouldContain "provder"
        shouldThrow<IllegalStateException> { JsonSchemaExporter(broken).export("things") }
        shouldThrow<IllegalArgumentException> {
            registry {
                define("a") {}
                define("a") {}
            }
        }
    }

    @Test
    @Tag("R-SCM-06")
    fun `the JSON Schema — a defined section once under defs, referred to by its keys`() {
        val json = checkNotNull(JsonSchemaExporter(providers).export("things"))

        json shouldContain "\"section-provider\""
        json shouldContain "\"#/\$defs/section-provider\""
    }

    @Test
    @Tag("R-SCM-07")
    fun `exactly one of the keys — none or two is QL-CFG-025, one is fine`() {
        val loot =
            registry {
                schema("things") {
                    key("item", text())
                    key("table", text())
                    key("loot", text())
                    exactlyOne("item", "table", "loot")
                }
            }

        loot.check("item: x").second shouldBe emptyList()
        val none =
            loot
                .check("other: 1")
                .second
                .filter { it.code == DiagnosticCode.EXACTLY_ONE }
                .single()
        none.message shouldContain """one of "item", "table", "loot" is needed"""
        val two = loot.check("item: x\ntable: y").second.single()
        two.code.id shouldBe "QL-CFG-025"
        two.pos shouldBe SourcePos("test.yml", 2, 1)
        shouldThrow<IllegalArgumentException> { registry { schema("things") { exactlyOne("a", "b") } } }
        shouldThrow<IllegalArgumentException> {
            registry {
                schema("things") {
                    key("a", text())
                    exactlyOne("a")
                }
            }
        }
    }

    @Test
    @Tag("R-SCM-08")
    fun `an absent section with defaults — filled with the defaults of its keys, nested ones too`() {
        val flares =
            registry {
                schema("things") {
                    key("flare", defaults = true) {
                        key("provider", text(), default = "caller")
                        key("radius", int(), default = 8)
                        key("note", text())
                        key("style", defaults = true) { key("color", text(), default = "gold") }
                    }
                }
            }

        val (tree, found) = flares.check("other: 1")

        found.map { it.code } shouldBe listOf(DiagnosticCode.UNKNOWN_KEY)
        plain(tree["flare"]) shouldBe
            mapOf("provider" to "caller", "radius" to "8", "style" to mapOf("color" to "gold"))
        // A section that is written keeps what it says, and gets the defaults of the keys it leaves out.
        plain(flares.check("flare: { radius: 2 }").first["flare"]) shouldBe
            mapOf("radius" to "2", "provider" to "caller", "style" to mapOf("color" to "gold"))
    }

    @Test
    @Tag("R-SCM-08")
    fun `section defaults with a required key and no default, or on a reference — refused at registration`() {
        shouldThrow<IllegalArgumentException> {
            registry { schema("things") { key("flare", defaults = true) { key("provider", text(), required = true) } } }
        }.message.orEmpty() shouldContain "provider"
        shouldThrow<IllegalArgumentException> {
            registry { schema("things") { key("flare", ref("x"), default = SectionDefaults) } }
        }
        shouldThrow<IllegalArgumentException> {
            registry { schema("things") { key("flare", text(), default = SectionDefaults) } }
        }
    }
}

private fun emptySource(): ContentSource =
    ContentSource(
        java.nio.file.Files
            .createTempDirectory("quill"),
        listOf(Category("things", "things")),
    )
