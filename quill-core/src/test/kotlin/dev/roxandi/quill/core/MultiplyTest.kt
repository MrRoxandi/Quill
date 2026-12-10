package dev.roxandi.quill.core

import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueType
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-07")
class MultiplyTest {
    private val values =
        ValueRegistry().apply {
            registerDurationUnit("gd", ticks = 24_000)
            registerRatioUnit("b")
        }

    private var sink = DiagnosticSink()

    private fun merged(
        inherited: String,
        change: String,
    ): Any? {
        sink = DiagnosticSink()
        val layers = listOf(yaml("a: $inherited", "base.yml"), yaml("a: \"$change\"", "over.yml"))
        return plain(LayerStack.merge(layers, sink, values)["a"])
    }

    @Test
    fun `every quantity times a factor — the canonical text of its type, read back without errors`() {
        val table: List<Triple<String, String, Pair<String, ValueType<*>>>> =
            listOf(
                Triple("10", "*1.5", "15" to values.decimal),
                Triple("0.8", "*0.5", "0.4" to values.chance),
                Triple("\"12\"", "*2", "24" to values.decimal),
                Triple("\"0\"", "*3", "0" to values.decimal),
                Triple("4/h", "*1.5", "6/h" to values.rate),
                Triple("0.1/s", "*3", "0.3/s" to values.rate),
                Triple("3/10m", "*2", "6/10m" to values.rate),
                Triple("6/4b", "*1.5", "9/4b" to values.ratio),
                Triple("30s", "*1.5", "45s" to values.duration),
                Triple("1h30m", "*2", "3h" to values.duration),
                Triple("1h30m", "*1.5", "135m" to values.duration),
                Triple("20t", "*0.5", "10t" to values.duration),
                Triple("1gd", "*5", "5gd" to values.duration),
                // The longest unit that divides the product wins: six game days of 20 minutes are two hours.
                Triple("3gd", "*2", "2h" to values.duration),
                Triple("3..6", "*1.5", "4.5..9" to values.numberRange),
                Triple("20s..40s", "*0.5", "10s..20s" to values.durationRange),
                Triple("5%", "*1.5", "7.5%" to values.chance),
                Triple("50%", "*2", "100%" to values.chance),
            )
        table.forEach { (inherited, change, expected) ->
            val (text, type) = expected
            merged(inherited, change) shouldBe text
            sink.diagnostics.shouldHaveNoDiagnostics()
            type.parse(yaml("a: \"$text\"")["a"]!!, sink).shouldNotBeNull()
            sink.diagnostics.shouldHaveNoDiagnostics()
        }
    }

    @Test
    fun `a product that is not a valid value, or a value that is not a quantity — QL-CFG-021 with a hint`() {
        val table =
            listOf(
                Triple("1s", "*0.01", "is not a whole number of ticks"),
                Triple("100000000000000000t", "*1000", "is too long"),
                Triple("60%", "*2", "is a chance above 100%"),
                Triple("1e300/s", "*9999999999999999999", "is too large"),
                Triple("hello", "*2", "cannot be multiplied"),
                Triple("minecraft:barrel", "*2", "cannot be multiplied"),
                Triple("\"=online + 1\"", "*2", "cannot be multiplied"),
                Triple("\"normal(1.0, 0.1)\"", "*2", "cannot be multiplied"),
                Triple("30s", "+5", "it needs a number above it"),
                Triple("5%", "-1", "it needs a number above it"),
            )
        table.forEach { (inherited, change, reason) ->
            merged(inherited, change) shouldBe plain(yaml("a: $inherited")["a"])
            val diagnostic = sink.diagnostics.single()
            diagnostic.code shouldBe DiagnosticCode.VALUE_TYPE
            diagnostic.pos shouldBe SourcePos("over.yml", 1, 4)
            diagnostic.message shouldContain reason
            if (change.startsWith('*')) diagnostic.hint.shouldNotBeNull()
        }
    }

    @Test
    fun `a multiplier without an inherited value — QL-CFG-021 and no key`() {
        sink = DiagnosticSink()
        val tree = LayerStack.merge(listOf(yaml("b: 1"), yaml("a: \"*2\"", "over.yml")), sink, values)

        tree["a"] shouldBe null
        sink.diagnostics.codes() shouldBe listOf("QL-CFG-021")
        sink.diagnostics.single().pos shouldBe SourcePos("over.yml", 1, 4)
    }

    @Test
    fun `a merger without a registry — the built-in units`() {
        sink = DiagnosticSink()
        val tree = Merger(sink).merge(yaml("a: 30s"), yaml("a: \"*2\""))

        plain(tree) shouldBe mapOf("a" to "1m")
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}
