package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.GoldenFile
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-SCM-04")
// The JSON keys hold `$`, which a raw string cannot hold literally.
@Suppress("StringShouldBeRawString")
class JsonSchemaTest {
    @Test
    fun `the schema of the examples — golden`() {
        val exporter = JsonSchemaExporter(thingsRegistry())

        GoldenFile.assertMatches("schema/things.json", checkNotNull(exporter.export("things")))
    }

    @Test
    fun `every category — exported by its name`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") { key("name", text()) }
                schema("drops") { key("rows", int(1..6), default = 3) }
            }
        val exporter = JsonSchemaExporter(registry)

        exporter.exportAll().keys shouldBe setOf("drops", "things")
        assertNull(exporter.export("nothing"))
        assertTrue("\"minimum\": 1" in checkNotNull(exporter.export("drops")), "the range is in the schema")
        assertTrue("\"maximum\": 6" in checkNotNull(exporter.export("drops")), "the range is in the schema")
        assertTrue("\"default\": 3" in checkNotNull(exporter.export("drops")), "the default is in the schema")
    }

    @Test
    fun `the draft — 2020-12, with the inherited value in its definitions`() {
        val json = checkNotNull(JsonSchemaExporter(thingsRegistry()).export("things"))

        assertTrue("\"\$schema\": \"https://json-schema.org/draft/2020-12/schema\"" in json, json)
        assertTrue("\"\$ref\": \"#/\$defs/inherited\"" in json, json)
        // The schema of a file must not require a key: a template may provide it.
        assertTrue("\"required\"" !in json, json)
    }

    @Test
    fun `text in the schema — escaped`() {
        val quote = '"'
        val slash = '\\'
        val registry =
            SchemaRegistry().apply {
                schema("things") { key("a$quote$slash\n", choice("\u0001")) }
            }
        val json = checkNotNull(JsonSchemaExporter(registry).export("things"))

        assertTrue("${quote}a$slash$quote$slash$slash${slash}u000a$quote" in json, json)
        assertTrue("$quote${slash}u0001$quote" in json, json)
    }

    @Test
    fun `a key of an absent feature and an open key — described in the schema`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("flag", text(), requiresFeature = "worldguard")
                    open("params")
                    key("on", handlers(THING_EVENTS))
                }
            }
        val json = checkNotNull(JsonSchemaExporter(registry).export("things"))

        assertTrue("\"description\": \"Needs worldguard.\"" in json, json)
        assertTrue("\"start\"" in json && "\"tick\"" in json && "\"finish\"" in json, json)
        // An open key takes map keys of the author's choice.
        assertTrue("\"params\":" in json, json)
    }

    @Test
    fun `a pattern, a union and an unbounded number — described in the schema`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("ref", id())
                    key("either", anyOf(int(1..3), list(text())))
                    key("count", int())
                    key("on", handlers())
                }
            }
        val json = checkNotNull(JsonSchemaExporter(registry).export("things"))

        // An id carries its pattern (R-SCM-04).
        assertTrue("\"pattern\": \"^[a-z0-9_.-]+" in json, json)
        assertTrue("\"anyOf\"" in json, json)
        // The range of one key is written and the whole range of the other is not.
        Regex("\"minimum\"").findAll(json).count() shouldBe 1
        // An `on:` block of a consumer that declared no events still takes event names.
        assertTrue("\"additionalProperties\"" in json, json)
    }

    @Test
    fun `an unknown key — not refused by the schema, as the compiler only warns`() {
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("name", text())
                    key("meta") { key("color", color()) }
                }
            }
        val json = checkNotNull(JsonSchemaExporter(registry).export("things"))

        assertTrue("\"additionalProperties\": false" !in json, json)
    }

    @Test
    fun `a default of the YAML tree — written as its value`() {
        val pos = SourcePos("things", 1, 1)
        val registry =
            SchemaRegistry().apply {
                schema("things") {
                    key("label", text(), default = ScalarNode("gold", ScalarType.STRING, pos))
                    key("rows", int(1..6), default = ScalarNode("3", ScalarType.INT, pos))
                    key("on", bool(), default = ScalarNode("true", ScalarType.BOOL, pos))
                    key("tags", list(text()), default = ListNode(listOf(ScalarNode("a", ScalarType.STRING, pos)), pos))
                    key(
                        "weights",
                        map(text()),
                        default =
                            MapNode(
                                mapOf(
                                    "a" to
                                        MapEntry(
                                            ScalarNode("a", ScalarType.STRING, pos),
                                            ScalarNode("1", ScalarType.INT, pos),
                                        ),
                                ),
                                pos,
                            ),
                    )
                }
            }
        val json = checkNotNull(JsonSchemaExporter(registry).export("things"))

        assertTrue("\"default\": \"gold\"" in json, json)
        assertTrue("\"default\": 3" in json, json)
        assertTrue("\"default\": true" in json, json)
        assertTrue("\"default\": [\n" in json && "\"a\"" in json, json)
        assertTrue("\"default\": {\n" in json && "\"a\": 1" in json, json)
        assertTrue("ScalarNode" !in json && "MapNode" !in json, json)
    }
}
