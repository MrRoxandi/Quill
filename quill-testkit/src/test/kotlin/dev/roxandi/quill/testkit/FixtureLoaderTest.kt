package dev.roxandi.quill.testkit

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class FixtureLoaderTest {
    @Test
    fun `every example is loaded by its path`() {
        val all = FixtureLoader.all()

        all.keys.shouldContainAll(
            "things/box.yml",
            "things/values.yml",
            "things/templates/base.yml",
            "packs/demo/pack.yml",
        )
        all.size shouldBeGreaterThan 6
        all.entries.filter { it.value.isEmpty() } shouldBe emptyList()
    }

    @Test
    fun `a folder of the consumer — read the same way`(
        @org.junit.jupiter.api.io.TempDir dir: java.nio.file.Path,
    ) {
        dir.resolve("a").toFile().mkdirs()
        dir.resolve("a/x.yml").toFile().writeText("k: v")

        val fixtures = FixtureLoader.at(dir)

        fixtures.all() shouldBe mapOf("a/x.yml" to "k: v")
        fixtures.text("a/x.yml") shouldBe "k: v"
    }

    @Test
    fun `one example is read by its path`() {
        FixtureLoader.text("packs/demo/pack.yml") shouldContain "id: demo"
    }
}
