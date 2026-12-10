package dev.roxandi.quill.testkit

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SmokeTest {
    @Test
    fun `module compiles and runs tests`() {
        "quill-testkit" shouldBe "quill-testkit"
    }
}
