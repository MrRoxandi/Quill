package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode
import org.apache.commons.jexl3.JexlContext
import org.apache.commons.jexl3.JexlException
import org.apache.commons.jexl3.MapContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration

private val ATTACKS =
    listOf(
        "''.getClass()",
        "''.class.forName('java.lang.Runtime')",
        "phase.getClass()",
        "night.class",
        "java.lang.System",
        "java.lang.System.exit(1)",
        "System:exit(1)",
        "new('java.io.File','x')",
        "new java.io.File('x')",
        "x = 1",
        "x += 1",
        "trust += 1",
        "trust := 1",
        "trust++ > 0",
        "--trust > 0",
        "var x = 1",
        "let x = 1",
        "const x = 1",
        "night; night",
        "for (x : [1]) { x }",
        "for(;;) true",
        "while (true) {}",
        "do {} while (true)",
        "if (night) true",
        "function(x) { x }",
        "x -> x",
        "(x) => x",
        "return true",
        "import java.lang",
        "#pragma jexl.import java.lang",
        "## comment",
        "night // comment",
        "night /* comment */",
        "{'a': 1}",
        "[1, 2]",
        "phase[0] = 'a'",
        "phase =~ 'a*'",
        "phase =~ '(a+)+b'",
        "phase !~ phase",
        "phase =~ ~/a+/",
        "size(phase) > 0",
        "empty(phase)",
        "night instanceof Integer",
        "null = night",
        "night ?: true",
        "phase ?? 1",
        "phase?.length",
        "`\${night}`",
        "phase = 'a\\'b'",
        "light & 1 ^ 2",
        "1 << 40 > 0",
        "drop.true",
        "online.",
        "unknown[0]",
        "hx = 1",
        "var",
    )

@Tag("R-EXP-03")
class SandboxTest {
    @Test
    fun `an escape attempt — does not compile`() {
        ATTACKS.forEach { source ->
            val compiling = Compiling()
            assertNull(compiling.condition(source), source)
            val found = compiling.diagnostics.diagnostics.single()
            // `size(…)` and `empty(…)` are simply not names of the scope.
            val unknown = found.code == DiagnosticCode.EXPR_UNKNOWN_NAME && ("size(" in source || "empty(" in source)
            val refused = found.code in setOf(DiagnosticCode.EXPR_FORBIDDEN, DiagnosticCode.EXPR_SYNTAX)
            assertTrue(refused || unknown, "$source: $found")
        }
    }

    @Test
    fun `the examples of the rule — QL-EXP-010`() {
        listOf(
            "''.getClass()",
            "new('java.io.File','x')",
            "x = 1",
            "for(;;)",
            "while (true) {}",
            "x -> x",
            "java.lang.System",
        ).forEach {
            val compiling = Compiling()
            compiling.condition(it)
            assertEquals(
                DiagnosticCode.EXPR_FORBIDDEN,
                compiling.diagnostics.diagnostics
                    .single()
                    .code,
                it,
            )
            assertEquals(
                AT,
                compiling.diagnostics.diagnostics
                    .single()
                    .pos,
                it,
            )
        }
    }

    // The second line of defence: JEXL itself, given the text our parser would never produce.
    @Test
    fun `a generated text that breaks the grammar — JEXL refuses it`() {
        val engine = newSandbox()
        val view = ExprView(emptyList(), FakeContext())
        val context: JexlContext = MapContext(mutableMapOf<String, Any>("_" to view, "s" to "text"))
        val attacks =
            listOf(
                "''.getClass()",
                "''.class",
                "s.getClass()",
                "s.class.classLoader",
                "s.length()",
                "_.getClass()",
                "_.class",
                "_.class.classLoader",
                "_.hashCode()",
                "_.toString()",
                "_.wait()",
                "_.context",
                "_.accesses",
                "_.getContext().value('x', null)",
                "new('java.io.File','x')",
                "new('java.lang.String','x')",
                "x = 1",
                "s = 1",
                "s += 1",
                "for (i : [1]) i",
                "while (true) true",
                "var x = 1; x",
                "x -> x",
                "function() { 1 }",
                "#pragma jexl.import java.lang\n1",
                "System:exit(1)",
            )
        attacks.forEach { attack ->
            assertThrows(JexlException::class.java, { engine.createExpression(attack).evaluate(context) }, attack)
        }
    }

    @Test
    fun `huge and deeply nested input — refused at once`() {
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val huge =
                listOf(
                    "night" + " & night".repeat(100_000),
                    "phase = '" + "a".repeat(100_000) + "'",
                    "light > " + "9".repeat(100_000),
                    "(".repeat(2000) + "night" + ")".repeat(2000),
                    "(".repeat(33) + "night" + ")".repeat(33),
                    "!".repeat(33) + "night",
                    "light > " + "-".repeat(33) + "1",
                    "min(".repeat(500),
                    "players_near(".repeat(40) + "drop.tier" + ", 1)".repeat(40) + " > 0",
                    "night ? ".repeat(40) + "night" + " : night".repeat(40),
                    "night" + " & night".repeat(300),
                    "light > 1" + " + 1".repeat(600),
                )
            huge.forEach {
                val compiling = Compiling()
                assertNull(compiling.condition(it), it.take(40))
                assertEquals(1, compiling.diagnostics.diagnostics.size)
            }
        }
    }

    @Test
    fun `any input on a small thread — no stack overflow`() {
        val sources =
            listOf(
                "a" + ":a".repeat(1999),
                "phase = a" + ":a".repeat(1990),
                "#" + "a".repeat(3999),
                "'" + "a".repeat(3998) + "'",
                "1".repeat(4000),
                " ".repeat(4000),
                "night" + " | night".repeat(255),
                "(".repeat(32) + "night" + ")".repeat(32),
                "light > 1" + " + 1".repeat(510),
                "!(".repeat(16) + "night" + ")".repeat(16),
            )
        var failure: Throwable? = null
        val thread =
            Thread(null, {
                sources.forEach {
                    Compiling().condition(it)?.test(
                        FakeContext(
                            mapOf(
                                "night" to false,
                                "light" to 1,
                            ),
                        ),
                    )
                }
            }, "small", 256 * 1024L)
        thread.setUncaughtExceptionHandler { _, e -> failure = e }
        thread.start()
        thread.join()
        assertNull(failure)
    }

    @Test
    fun `the largest accepted input — compiles and evaluates quickly`() {
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val compiling = Compiling()
            val sources =
                listOf(
                    "(".repeat(32) + "night" + ")".repeat(32),
                    "night" + " | night".repeat(255),
                    "phase in [" + List(300) { "block_$it" }.joinToString() + "]",
                    // Nesting that a backtracking parser would take exponential time on.
                    "players_near(".repeat(31) + "drop.tier" + ", 1)".repeat(31) + " > 0",
                    "- ".repeat(32) + "1 > 0",
                    "!(".repeat(16) + "night" + ")".repeat(16),
                    "(night ? ".repeat(16) + "night" + " : night)".repeat(16),
                    "((night & ".repeat(16) + "night" + ") | night)".repeat(16),
                )
            sources.forEach { compiling.condition(it)!!.test(FakeContext(mapOf("night" to false, "phase" to "x"))) }
            val big = compiling.formula("1000000000000 * ".repeat(25) + "1000000000000")!!
            assertEquals(-1.0, big.evaluate(FakeContext(), -1.0))
            assertEquals(emptyList<Any>(), compiling.diagnostics.diagnostics)
        }
    }

    @Test
    fun `a value of another type than declared — never reaches JEXL`() {
        val compiling = Compiling()
        val expression = compiling.condition("phase = 'a'")!!
        listOf<Any>(listOf("a"), Any(), Runtime.getRuntime(), "a".repeat(2000)).forEach {
            compiling.clock.advanceTicks(1200)
            assertEquals(false, expression.test(FakeContext(mapOf("phase" to it))))
        }
        assertEquals(4, compiling.warnings.size)
    }
}
