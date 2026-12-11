package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.VirtualClock
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val CONFIG =
    """
    # the header of the file
    config-version: 1
    name: box        # the name
    meta:
      # the size of the box
      size: 10
      shape: square
    """.trimIndent() + "\n"

private val MIGRATED =
    """
    # the header of the file
    config-version: 2
    name: crate        # the name
    meta:
      # the size of the box
      size: 20
      shape: square
    extra: true
    """.trimIndent() + "\n"

/** The second version: another name, another size and a new key. */
private val SECOND =
    ConfigMigration(1, 2) { tree ->
        val meta = tree.entries.getValue("meta").value as MapNode
        val size = meta.entries.getValue("size").value
        tree
            .with("name", text("crate", tree.pos))
            .with("meta", meta.with("size", whole("20", size.pos)))
            .plus("extra", ScalarNode("true", ScalarType.BOOL, tree.pos))
    }

private fun text(
    value: String,
    pos: SourcePos,
): RawNode = ScalarNode(value, ScalarType.STRING, pos)

private fun whole(
    value: String,
    pos: SourcePos,
): RawNode = ScalarNode(value, ScalarType.INT, pos)

private fun MapNode.with(
    name: String,
    value: RawNode,
): MapNode = MapNode(entries + (name to MapEntry(entries.getValue(name).key, value)), pos)

private fun MapNode.plus(
    name: String,
    value: RawNode,
): MapNode = MapNode(entries + (name to MapEntry(ScalarNode(name, ScalarType.STRING, pos), value)), pos)

@Tag("R-CFG-12")
class ConfigMigrationTest {
    private val clock = VirtualClock()

    private fun file(
        root: Path,
        text: String = CONFIG,
    ): Path = root.resolve("config.yml").also { it.writeText(text) }

    @Test
    fun `version 1 to version 2 — the comments stay and a backup is written`(
        @TempDir root: Path,
    ) {
        val config = file(root)

        val diagnostics = ConfigMigrator(listOf(SECOND), clock).migrate(config)

        diagnostics shouldBe emptyList()
        config.readText() shouldBe MIGRATED
        val backup = root.resolve(".backup").resolve("1970-01-01_00-00").resolve("config.yml")
        backup.readText() shouldBe CONFIG
    }

    @Test
    fun `the backup folder — the local time of the clock`(
        @TempDir root: Path,
    ) {
        clock.setZoned(ZonedDateTime.of(2026, 12, 10, 18, 40, 0, 0, ZoneId.of("Europe/Berlin")))
        val config = file(root)

        ConfigMigrator(listOf(SECOND), clock).migrate(config) shouldBe emptyList()

        root
            .resolve(".backup")
            .resolve("2026-12-10_18-40")
            .resolve("config.yml")
            .exists() shouldBe true
    }

    @Test
    fun `a step that throws — QL-CFG-050 and the file is not touched`(
        @TempDir root: Path,
    ) {
        val config = file(root)
        val broken = ConfigMigration(1, 2) { error("boom") }

        val diagnostics = ConfigMigrator(listOf(broken), clock).migrate(config)

        val diagnostic = diagnostics.single()
        diagnostic.code shouldBe DiagnosticCode.MIGRATION_FAILED
        diagnostic.severity shouldBe Severity.ERROR
        diagnostic.message shouldBe "the migration from 1 to 2 failed: boom"
        config.readText() shouldBe CONFIG
        root.resolve(".backup").exists() shouldBe false
    }

    @Test
    fun `a chain — every step is applied in order`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nname: box\n")
        val first = ConfigMigration(1, 2) { tree -> tree.plus("a", whole("1", tree.pos)) }
        val second = ConfigMigration(2, 3) { tree -> tree.plus("b", whole("2", tree.pos)) }

        val diagnostics = ConfigMigrator(listOf(first, second), clock).migrate(config)

        diagnostics shouldBe emptyList()
        config.readText() shouldBe
            """
            config-version: 3
            name: box
            a: 1
            b: 2
            """.trimIndent() + "\n"
    }

    @Test
    fun `a file of the current version — nothing is written and no backup is made`(
        @TempDir root: Path,
    ) {
        val current = CONFIG.replace("config-version: 1", "config-version: 2")
        val config = file(root, current)

        ConfigMigrator(listOf(SECOND), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe current
        root.resolve(".backup").exists() shouldBe false
    }

    @Test
    fun `a removed key — its lines go and the tree still reads back`(
        @TempDir root: Path,
    ) {
        val config = file(root)
        val removal =
            ConfigMigration(1, 2) { tree ->
                MapNode(LinkedHashMap(tree.entries - "meta"), tree.pos)
            }

        ConfigMigrator(listOf(removal), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            # the header of the file
            config-version: 2
            name: box        # the name
            """.trimIndent() + "\n"
    }

    @Test
    fun `a file that does not read back — QL-CFG-050 and the file is not touched`(
        @TempDir root: Path,
    ) {
        val config = file(root)
        // A text with a line break cannot be written back as it was written.
        val folding = ConfigMigration(1, 2) { tree -> tree.with("name", text("a\nb", tree.pos)) }

        val diagnostics = ConfigMigrator(listOf(folding), clock).migrate(config)

        diagnostics.single().code shouldBe DiagnosticCode.MIGRATION_FAILED
        diagnostics.single().message shouldBe "the migrated file does not read back"
        config.readText() shouldBe CONFIG
    }

    @Test
    fun `a file without a version — QL-CFG-050`(
        @TempDir root: Path,
    ) {
        val config = file(root, "name: box\n")

        val diagnostics = ConfigMigrator(listOf(SECOND), clock).migrate(config)

        diagnostics.single().code shouldBe DiagnosticCode.MIGRATION_FAILED
        diagnostics.single().message shouldBe "the file has no whole \"config-version\""
        config.readText() shouldBe "name: box\n"
    }

    @Test
    fun `a broken file — QL-CFG-001 and nothing is written`(
        @TempDir root: Path,
    ) {
        val config = file(root, "a: [1, }\n")

        val diagnostics = ConfigMigrator(listOf(SECOND), clock).migrate(config)

        diagnostics.shouldHaveDiagnostic("QL-CFG-001", file = "config.yml")
        config.readText() shouldBe "a: [1, }\n"
    }

    @Test
    fun `a file of one list — QL-CFG-050`(
        @TempDir root: Path,
    ) {
        val config = file(root, "- a\n")

        val diagnostics = ConfigMigrator(listOf(SECOND), clock).migrate(config)

        diagnostics.single().code shouldBe DiagnosticCode.MIGRATION_FAILED
        diagnostics.single().message shouldBe "the file has no keys"
    }

    @Test
    fun `a path that cannot be read — QL-CFG-050`(
        @TempDir root: Path,
    ) {
        val diagnostics = ConfigMigrator(listOf(SECOND), clock).migrate(root)

        diagnostics.single().code shouldBe DiagnosticCode.MIGRATION_FAILED
        diagnostics.single().message.startsWith("cannot read the file") shouldBe true
        Files.exists(root) shouldBe true
    }

    @Test
    fun `a scalar that becomes a block — written as lines under its key`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nmeta: flat\n")
        val step =
            ConfigMigration(1, 2) { tree ->
                val at =
                    tree.entries
                        .getValue("meta")
                        .value.pos
                val shape = MapEntry(ScalarNode("shape", ScalarType.STRING, at), text("round", at))
                tree.with("meta", MapNode(linkedMapOf("shape" to shape), at))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            meta:
              shape: round
            """.trimIndent() + "\n"
    }

    @Test
    fun `a block that becomes a scalar — one line instead of the lines of the key`(
        @TempDir root: Path,
    ) {
        val config =
            file(
                root,
                """
                config-version: 1
                meta:
                  shape: round
                  size: 3
                """.trimIndent() + "\n",
            )
        val step = ConfigMigration(1, 2) { tree -> tree.with("meta", text("flat", tree.pos)) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            meta: flat
            """.trimIndent() + "\n"
    }

    @Test
    fun `a list — replaced as a whole`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\ntags: [a, b]\n")
        val step =
            ConfigMigration(1, 2) { tree ->
                val at =
                    tree.entries
                        .getValue("tags")
                        .value.pos
                tree.with("tags", ListNode(listOf(text("c", at), text("d", at)), at))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            tags:
              - c
              - d
            """.trimIndent() + "\n"
    }

    @Test
    fun `a new key inside a nested map — appended under its own indentation`(
        @TempDir root: Path,
    ) {
        val config =
            file(
                root,
                """
                config-version: 1
                meta:
                  shape: round
                """.trimIndent() + "\n",
            )
        val step =
            ConfigMigration(1, 2) { tree ->
                val meta = tree.entries.getValue("meta").value as MapNode
                tree.with("meta", meta.plus("size", whole("3", meta.pos)))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            meta:
              shape: round
              size: 3
            """.trimIndent() + "\n"
    }

    @Test
    fun `a flow map that grows — written as a block`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nmeta: { shape: round }\n")
        val step =
            ConfigMigration(1, 2) { tree ->
                val meta = tree.entries.getValue("meta").value as MapNode
                tree.with("meta", meta.plus("size", whole("3", meta.pos)))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            meta:
              shape: round
              size: 3
            """.trimIndent() + "\n"
    }

    @Test
    fun `a text that reads as another type — quoted so that it stays text`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nname: box\n")
        val step =
            ConfigMigration(1, 2) { tree ->
                tree
                    .with("name", text("true", tree.pos))
                    .plus("note", ScalarNode("null", ScalarType.NULL, tree.pos))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            name: 'true'
            note: ~
            """.trimIndent() + "\n"
    }

    @Test
    fun `a step that drops the version key — the version is written back`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nname: box\n")
        val step = ConfigMigration(1, 2) { tree -> MapNode(LinkedHashMap(tree.entries - "config-version"), tree.pos) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            name: box
            """.trimIndent() + "\n"
    }

    @Test
    fun `a step that goes backwards — refused at registration`() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            ConfigMigration(2, 2) { it }
        }
    }

    @Test
    fun `a cycle of steps — refused at registration`() {
        // 1 to 3, 3 to 2 and 2 to 1 would loop; the step 3 to 2 is refused by its own check.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            ConfigMigration(3, 2) { it }
        }
    }

    @Test
    fun `a text with a colon and a space — quoted so that the file reads back`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nname: box\n")
        val step = ConfigMigration(1, 2) { tree -> tree.with("name", text("Cargo: hello ", tree.pos)) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe "config-version: 2\nname: 'Cargo: hello '\n"
    }

    @Test
    fun `a block scalar that ends the map — a new key goes after its lines`(
        @TempDir root: Path,
    ) {
        val config =
            file(
                root,
                """
                config-version: 1
                size: 3
                text: |
                  first
                  second
                """.trimIndent() + "\n",
            )
        val step = ConfigMigration(1, 2) { tree -> tree.plus("extra", whole("1", tree.pos)) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            size: 3
            text: |
              first
              second
            extra: 1
            """.trimIndent() + "\n"
    }

    @Test
    fun `a quoted hex colour — replaced without the text of the old value`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\ncolor: '#ff0000'\n")
        val step = ConfigMigration(1, 2) { tree -> tree.with("color", text("#00ff00", tree.pos)) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe "config-version: 2\ncolor: '#00ff00'\n"
    }

    @Test
    fun `a quoted value with a comment — the comment stays after the closing quote`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\ncolor: '#ff0000' # main\n")
        val step = ConfigMigration(1, 2) { tree -> tree.with("color", text("#00ff00", tree.pos)) }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe "config-version: 2\ncolor: '#00ff00' # main\n"
    }

    @Test
    fun `a key added to an empty flow map — written as a block under the key`(
        @TempDir root: Path,
    ) {
        val config = file(root, "config-version: 1\nfoo: {}\n")
        val step =
            ConfigMigration(1, 2) { tree ->
                val foo = tree.entries.getValue("foo").value as MapNode
                tree.with("foo", foo.plus("bar", whole("1", foo.pos)))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            foo:
              bar: 1
            """.trimIndent() + "\n"
    }

    @Test
    fun `a key added to a nested empty flow map — indented under its parent key`(
        @TempDir root: Path,
    ) {
        val config =
            file(
                root,
                """
                config-version: 1
                meta:
                  foo: {}
                """.trimIndent() + "\n",
            )
        val step =
            ConfigMigration(1, 2) { tree ->
                val meta = tree.entries.getValue("meta").value as MapNode
                val foo = meta.entries.getValue("foo").value as MapNode
                tree.with("meta", meta.with("foo", foo.plus("bar", whole("1", foo.pos))))
            }

        ConfigMigrator(listOf(step), clock).migrate(config) shouldBe emptyList()

        config.readText() shouldBe
            """
            config-version: 2
            meta:
              foo:
                bar: 1
            """.trimIndent() + "\n"
    }

    @Test
    fun `two migrations from one version — refused at registration`() {
        val error =
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                ConfigMigrator(listOf(ConfigMigration(1, 2) { it }, ConfigMigration(1, 3) { it }), clock)
            }

        error.message shouldBe "more than one migration starts from version 1"
    }
}
