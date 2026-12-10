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
    fun `one example is read by its path`() {
        FixtureLoader.text("packs/demo/pack.yml") shouldContain "id: demo"
    }
}
