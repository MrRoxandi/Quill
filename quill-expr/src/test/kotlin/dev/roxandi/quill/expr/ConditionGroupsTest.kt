package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.YamlLoader
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val VALUES = mapOf("night" to true, "online" to 10)

@Tag("R-EXP-08")
class ConditionGroupsTest {
    private val compiling = Compiling()

    private fun node(yaml: String): RawNode = YamlLoader.load("conditions.yml", yaml).root!!

    private fun check(yaml: String): Boolean =
        compiling.compiler.condition(node(yaml), compiling.diagnostics)!!.test(FakeContext(VALUES))

    @Test
    fun `a list of conditions — their conjunction`() {
        assertTrue(check("- night\n- online > 5"))
        assertFalse(check("- night\n- online > 50"))
        compiling.diagnostics.diagnostics.shouldBeEmpty()
    }

    @Test
    fun `any, all and not — the logical groups`() {
        assertTrue(check("any:\n  - online > 50\n  - night"))
        assertFalse(check("any:\n  - online > 50\n  - online > 60"))
        assertTrue(check("all:\n  - night\n  - online > 5"))
        assertFalse(check("all:\n  - night\n  - online > 50"))
        assertFalse(check("not: night"))
        assertTrue(check("not:\n  - online > 50"))
        compiling.diagnostics.diagnostics.shouldBeEmpty()
    }

    @Test
    fun `nested groups — one expression`() {
        val yaml =
            """
            all:
              - night
              - any:
                  - online > 100
                  - online > 5
            """.trimIndent()
        val expression = compiling.compiler.condition(node(yaml), compiling.diagnostics)!!
        expression.jexl shouldBe "((night) && ((online > 100) || (online > 5)))"
        assertTrue(expression.test(FakeContext(VALUES)))
        compiling.diagnostics.diagnostics.shouldBeEmpty()
    }

    @Test
    fun `a group of nothing — identity, a choice of nothing — never taken`() {
        assertTrue(check("[]"))
        assertFalse(check("any: []"))
        assertTrue(check("all: []"))
    }

    @Test
    fun `a group of one name — not a list`() {
        assertTrue(check("all: night"))
        assertFalse(check("any: sheltered"))
    }

    @Test
    fun `a broken part of a not — reported at its own position`() {
        assertNull(compiling.compiler.condition(node("not: onlien"), compiling.diagnostics))
        val found = compiling.diagnostics.diagnostics.single()
        found.code shouldBe DiagnosticCode.EXPR_UNKNOWN_NAME
        found.pos.line shouldBe 1
    }

    @Test
    fun `a wrong group — a list of any, all or not`() {
        val unknown =
            compiling.compiler.condition(
                node(
                    """
                    foo:
                      - night
                    """.trimIndent(),
                ),
                compiling.diagnostics,
            )
        assertNull(unknown)
        compiling.diagnostics.diagnostics
            .single()
            .code shouldBe DiagnosticCode.VALUE_TYPE

        val second = Compiling()
        val both =
            """
            any:
              - night
            all:
              - night
            """.trimIndent()
        assertNull(second.compiler.condition(node(both), second.diagnostics))
        second.diagnostics.diagnostics
            .single()
            .code shouldBe DiagnosticCode.VALUE_TYPE
    }

    @Test
    fun `a broken part — keeps its own position`() {
        assertNull(compiling.compiler.condition(node("- night\n- onlien > 1"), compiling.diagnostics))
        val found = compiling.diagnostics.diagnostics.single()
        found.code shouldBe DiagnosticCode.EXPR_UNKNOWN_NAME
        found.pos.line shouldBe 2
    }
}
