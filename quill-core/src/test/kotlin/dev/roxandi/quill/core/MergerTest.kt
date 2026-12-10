package dev.roxandi.quill.core

import dev.roxandi.quill.testkit.SeededRandom
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-07")
class MergerTest {
    private var sink = DiagnosticSink()

    private fun merge(vararg layers: String): Any? = plain(LayerStack.merge(layers.map { yaml(it) }, sink))

    private fun fresh() {
        sink = DiagnosticSink()
    }

    @Test
    fun `every suffix of the table gives its result`() {
        val base = "{ diet: [grain, seeds], needs: { hunger: { decay: 4 }, thirst: { decay: 3 } }, size: 10 }"
        val needs = mapOf("hunger" to mapOf("decay" to "4"), "thirst" to mapOf("decay" to "3"))

        fun expect(
            patch: String,
            diet: Any? = listOf("grain", "seeds"),
            expectedNeeds: Any? = needs,
            size: Any? = "10",
        ) {
            val expected = mapOf("diet" to diet, "needs" to expectedNeeds, "size" to size).filterValues { it != null }
            merge(base, patch) shouldBe expected
        }

        // A list is replaced, appended to or removed from.
        expect("diet: [grain]", diet = listOf("grain"))
        expect("diet+: [berries]", diet = listOf("grain", "seeds", "berries"))
        expect("diet-: [seeds, absent]", diet = listOf("grain"))
        // A map is merged deeply or replaced entirely.
        expect("needs: { thirst: ~ }", expectedNeeds = needs - "thirst")
        expect("needs!: { mood: 1 }", expectedNeeds = mapOf("mood" to "1"))
        expect(
            "needs: { hunger: { diet: [a] } }",
            expectedNeeds = needs + ("hunger" to mapOf("decay" to "4", "diet" to listOf("a"))),
        )
        // A null deletes the inherited key, also a whole map.
        expect("diet: ~", diet = null)
        expect("needs: ~", expectedNeeds = null)
        // A quoted number changes the inherited one instead of replacing it.
        expect("size: \"*1.5\"", size = "15")
        expect("size: \"+5\"", size = "15")
        expect("size: \"-5\"", size = "5")
        merge(base, "size: \"*0.5\"") shouldBe
            mapOf("diet" to listOf("grain", "seeds"), "needs" to needs, "size" to "5")
        // A scalar replaces a map and the other way round.
        expect("needs: none", expectedNeeds = "none")
        expect("diet: { a: 1 }", diet = mapOf("a" to "1"))

        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a suffix on a key the parent does not have is QL-CFG-013 and the value is applied`() {
        merge("{ a+: [x], c!: { d: 1 } }") shouldBe mapOf("a" to listOf("x"), "c" to mapOf("d" to "1"))

        sink.diagnostics.codes() shouldBe listOf("QL-CFG-013", "QL-CFG-013")
        val first = sink.diagnostics.first()
        first.severity shouldBe Severity.WARNING
        first.pos shouldBe SourcePos("test.yml", 1, 3)
        first.message shouldBe """the parent has no "a", so "a+" is applied as it is"""

        // Removing from nothing adds nothing, and a null value is not a suffix.
        fresh()
        merge("{ b-: [x], b: ~ }") shouldBe emptyMap<String, Any>()
        sink.diagnostics.codes() shouldBe listOf("QL-CFG-013")
    }

    @Test
    fun `a removal compares values, also of maps, lists and nulls`() {
        merge("a: [{ m: 1 }, { m: 2 }, [x], [y], ~]", "a-: [{ m: '1' }, [x], null]") shouldBe
            mapOf("a" to listOf(mapOf("m" to "2"), listOf("y")))

        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `a change that needs a number is QL-CFG-021 and the inherited value stays`() {
        val wrong =
            listOf(
                "a: 1" to "a+: [x]",
                "a: 1" to "a-: [x]",
                "a: [x]" to "a+: y",
                "a: [x]" to "a-: y",
                "a: [x]" to "a+: ~",
                "a: [x]" to "a: \"*2\"",
                "a: { b: 1 }" to "a: \"*2\"",
                "a: text" to "a: \"*2\"",
                "a: true" to "a: \"*2\"",
                "a: 0x1A" to "a: \"*2\"",
                "b: 1" to "a: \"*2\"",
                "b: 1" to "a: \"+2\"",
            )
        wrong.forEach { (base, patch) ->
            fresh()
            merge(base, patch) shouldBe plain(yaml(base))
            sink.diagnostics.codes() shouldBe listOf("QL-CFG-021")
            sink.diagnostics
                .single()
                .pos.line shouldBe 1
        }
    }

    @Test
    fun `a removed list of many elements does not hang`() {
        val list = (1..20_000).joinToString(", ", "[", "]")
        merge("a: $list", "a-: $list") shouldBe mapOf("a" to emptyList<String>())
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `merging independent keys does not depend on the order`() {
        val random = SeededRandom(5)
        repeat(100) {
            val keys = (0..8).map { "k$it" }

            fun layer(own: List<String>) = "{ " + own.joinToString { "$it: { v: ${random.nextInt(100)} }" } + " }"
            val split = keys.partition { random.nextInt(2) == 0 }
            val first = layer(split.first)
            val second = layer(split.second)

            @Suppress("UNCHECKED_CAST")
            val straight = merge("{ base: 1 }", first, second) as Map<String, Any?>
            straight shouldBe merge("{ base: 1 }", second, first)
        }
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `every value keeps the position of the layer that set it`() {
        val layers = listOf(yaml("{ a: 1, b: { c: 2 } }", "one.yml"), yaml("{ a: 3 }", "two.yml"))
        val tree = LayerStack.merge(layers, sink)

        tree["a"]!!.pos shouldBe SourcePos("two.yml", 1, 6)
        (tree["b"] as MapNode)["c"]!!.pos shouldBe SourcePos("one.yml", 1, 17)
        sink.diagnostics.shouldHaveNoDiagnostics()
    }

    @Test
    fun `no layers give an empty tree`() {
        LayerStack.merge(emptyList(), sink).entries shouldBe emptyMap<String, MapEntry>()
        sink.diagnostics.shouldHaveNoDiagnostics()
    }
}
