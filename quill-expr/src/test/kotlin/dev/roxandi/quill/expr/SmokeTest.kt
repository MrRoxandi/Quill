package dev.roxandi.quill.expr

import io.kotest.matchers.shouldBe
import org.apache.commons.jexl3.JexlBuilder
import org.junit.jupiter.api.Test

class SmokeTest {
    @Test
    fun `module compiles, runs tests and evaluates JEXL`() {
        val result = JexlBuilder().create().createExpression("1 + 1").evaluate(null)

        result shouldBe 2L
    }
}
