package dev.roxandi.quill.core

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

class SmokeTest {
    @Test
    fun `module compiles, runs tests and reads YAML`() {
        val yaml = Load(LoadSettings.builder().build()).loadFromString("id: box") as Map<*, *>

        yaml["id"] shouldBe "box"
    }
}
