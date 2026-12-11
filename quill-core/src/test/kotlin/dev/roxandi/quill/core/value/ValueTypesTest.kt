package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MILLIS_PER_TICK
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.YamlLoader
import dev.roxandi.quill.testkit.FixtureLoader
import dev.roxandi.quill.testkit.SeededRandom
import dev.roxandi.quill.testkit.shouldHaveNoDiagnostics
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalTime

private val POS = SourcePos("values.yml", 3, 7)

// A day of the game, the unit that docs/examples/things/values.yml says a consumer registers.
private const val GAME_DAY_TICKS = 24_000L

private const val MAX_TICKS = Long.MAX_VALUE / MILLIS_PER_TICK

// The registry of the tables: what a consumer sets up before it compiles content.
private val values =
    ValueRegistry().apply {
        registerDurationUnit("gd", GAME_DAY_TICKS)
        registerRatioUnit("b")
    }

private class Read<T>(
    val value: T?,
    val diagnostics: List<Diagnostic>,
)

private fun <T> ValueType<T>.outcome(node: RawNode): Read<T> {
    val sink = DiagnosticSink()
    return Read(parse(node, sink), sink.diagnostics)
}

private fun <T> ValueType<T>.outcome(
    text: String,
    type: ScalarType = ScalarType.STRING,
): Read<T> = outcome(ScalarNode(text, type, POS))

private fun <T> ValueType<T>.parsed(text: String): T? =
    outcome(text).also { it.diagnostics.shouldHaveNoDiagnostics() }.value

private fun <T> ValueType<T>.parsed(node: RawNode): T {
    val result = outcome(node)
    result.diagnostics.shouldHaveNoDiagnostics()
    return checkNotNull(result.value)
}

/** [valid] texts give their values; [invalid] ones give one `QL-CFG-021` at the node with an example in the hint. */
private fun <T> checkType(
    type: ValueType<T>,
    valid: Map<String, T>,
    invalid: List<String>,
) {
    valid.forEach { (text, expected) ->
        val result = type.outcome(text)
        result.diagnostics.shouldHaveNoDiagnostics()
        result.value shouldBe expected
    }
    invalid.forEach { text ->
        val result = type.outcome(text)
        result.value shouldBe null
        val diagnostic = result.diagnostics.single()
        diagnostic.code shouldBe DiagnosticCode.VALUE_TYPE
        diagnostic.pos shouldBe POS
        diagnostic.message shouldContain "expected"
        diagnostic.hint.orEmpty() shouldContain "for example"
    }
}

class ValueTypesTest {
    @Test
    @Tag("R-VAL-07")
    fun `milliseconds read a time shorter than a tick, a part of a millisecond is QL-CFG-021`() {
        val millis = ValueRegistry().millis
        checkType(
            millis,
            mapOf(
                "15ms" to java.time.Duration.ofMillis(15),
                "120ms" to java.time.Duration.ofMillis(120),
                "1.5s" to java.time.Duration.ofMillis(1_500),
                "1s200ms" to java.time.Duration.ofMillis(1_200),
                "2t" to java.time.Duration.ofMillis(100),
                "0" to java.time.Duration.ZERO,
            ),
            listOf("0.5ms", "120", "1x", "ms", "1.0001s", "-5ms"),
        )
        millis.format(java.time.Duration.ofMillis(1_500)) shouldBe "1500ms"
        millis.format(java.time.Duration.ofMillis(120_000)) shouldBe "2m"
        millis.format(java.time.Duration.ZERO) shouldBe "0ms"
        // The tick-based duration does not change.
        ValueRegistry().duration.outcome("120ms").value shouldBe null
    }

    @Test
    @Tag("R-VAL-06")
    fun `whole numbers and decimals read their text, a wrong one is QL-CFG-021`() {
        checkType(
            values.integer,
            mapOf("3" to 3, "-7" to -7, "0" to 0, "0007" to 7),
            listOf("", "3.0", "1e3", "x", "2147483648"),
        )
        checkType(
            values.decimal,
            mapOf("0.5" to 0.5, "-2" to -2.0, "1e3" to 1_000.0, "0" to 0.0),
            listOf("", "x", "1.2.3", "NaN", "Infinity", "1e999"),
        )
    }

    @Test
    @Tag("R-VAL-06")
    fun `text and booleans read their text, a wrong one is QL-CFG-021`() {
        checkType(values.text, mapOf("x" to "x", "" to "", "on" to "on"), emptyList())
        values.text.outcome("12", ScalarType.INT).value shouldBe "12"
        checkType(values.boolean, mapOf("true" to true, "false" to false, "True" to true), listOf("on", "yes", "1"))
    }

    @Test
    @Tag("R-VAL-06")
    fun `durations read ticks and units, a wrong one is QL-CFG-021`() {
        checkType(
            values.duration,
            mapOf(
                "20t" to QDuration(20),
                "30s" to QDuration(600),
                "1.5s" to QDuration(30),
                "2m" to QDuration(2_400),
                "1h" to QDuration(72_000),
                "2d" to QDuration(3_456_000),
                "3gd" to QDuration(72_000),
                "1h30m" to QDuration(108_000),
                "1m30s1t" to QDuration(1_801),
                "0" to QDuration.ZERO,
                "0s" to QDuration.ZERO,
            ),
            listOf(
                "",
                "5",
                "s",
                "-1s",
                "1.01s",
                "0.5t",
                "1x",
                "1 s",
                "1s 2s",
                "1S",
                "1e3s",
                ".5s",
                "1m30",
                "9999999999999999999d",
                "1".repeat(100_000) + "s",
            ),
        )
    }

    @Test
    @Tag("R-VAL-06")
    fun `speeds are an amount per a duration, a wrong one is QL-CFG-021`() =
        checkType(
            values.rate,
            mapOf(
                "6/s" to Rate(6.0, QDuration(20)),
                "4/h" to Rate(4.0, QDuration(72_000)),
                "0.5/gd" to Rate(0.5, QDuration(GAME_DAY_TICKS)),
                "3/10m" to Rate(3.0, QDuration(12_000)),
                "6/1h30m" to Rate(6.0, QDuration(108_000)),
                "0/t" to Rate(0.0, QDuration(1)),
            ),
            listOf("6", "/h", "6/", "-6/h", "6/x", "6/0s", "6/0", "6 / h", "6/h/h", "1e999/h", "a/h"),
        )

    @Test
    @Tag("R-VAL-06")
    fun `ratios are a count per a registered unit, a wrong one is QL-CFG-021`() =
        checkType(
            values.ratio,
            mapOf(
                "6/4b" to Ratio(6.0, 4.0, "b"),
                "1.5/2.5b" to Ratio(1.5, 2.5, "b"),
                "0/1b" to Ratio(0.0, 1.0, "b"),
            ),
            listOf("6/4", "6/b", "6/0b", "-6/4b", "6/-4b", "6b", "6/4m", "6/4b5"),
        )

    @Test
    @Tag("R-VAL-06")
    fun `ranges read both ends, a wrong one is QL-CFG-021`() {
        checkType(
            values.numberRange,
            mapOf(
                "0.85..1.15" to QRange(0.85, 1.15),
                "-2..-1" to QRange(-2.0, -1.0),
                "3..3" to QRange(3.0, 3.0),
            ),
            listOf("1", "..1", "1..", "1..2..3", "1...2", "a..b", "1 .. 2", "20s..40s"),
        )
        checkType(
            values.durationRange,
            mapOf(
                "20s..40s" to QRange(QDuration(400), QDuration(800)),
                "30s..2m" to QRange(QDuration(600), QDuration(2_400)),
                "0..1t" to QRange(QDuration.ZERO, QDuration(1)),
            ),
            listOf("20s", "20..40s", "20s..40", "1..2"),
        )
    }

    @Test
    @Tag("R-VAL-06")
    fun `distributions are normal, uniform or weighted, a wrong one is QL-CFG-021`() =
        checkType(
            values.distribution,
            mapOf(
                "normal(1.0, 0.1)" to Distribution.Normal(1.0, 0.1),
                "normal(-1,0)" to Distribution.Normal(-1.0, 0.0),
                "uniform(2, 5)" to Distribution.Uniform(2.0, 5.0),
                "weighted{a: 3, b: 1}" to Distribution.Weighted(mapOf("a" to 3.0, "b" to 1.0)),
                "weighted{W:0.5,s:0}" to Distribution.Weighted(mapOf("W" to 0.5, "s" to 0.0)),
            ),
            listOf(
                "normal(1)",
                "normal(1, -1)",
                "normal(1, 2, 3)",
                "normal(a, 1)",
                "normal 1, 2",
                "uniform(1)",
                "uniform(5, 2)",
                "weighted{}",
                "weighted{a}",
                "weighted{a: -1}",
                "weighted{a: 0}",
                "weighted{a: 1, a: 2}",
                "weighted{: 1}",
                "weighted{a b: 1}",
                "weighted{a: 1,}",
                "weighted(a: 1)",
                "1.0",
            ),
        )

    @Test
    @Tag("R-VAL-06")
    fun `chances are a share or a percentage, a wrong one is QL-CFG-021`() =
        checkType(
            values.chance,
            mapOf("0.05" to Chance(0.05), "5%" to Chance(0.05), "0" to Chance(0.0), "1" to Chance(1.0)),
            listOf("5", "-0.1", "101%", "%", "5 %", "NaN", ".5", "a"),
        )

    @Test
    @Tag("R-VAL-06")
    fun `ids, tags, colors, times and days read their text, a wrong one is QL-CFG-021`() {
        checkType(
            values.id,
            mapOf(
                "minecraft:barrel" to QId("barrel", "minecraft"),
                "roseloot:dungeon_rare" to QId("dungeon_rare", "roseloot"),
                "craftengine:farm:egg" to QId("farm:egg", "craftengine"),
                "plain" to QId("plain"),
                "dragons/drake_egg" to QId("dragons/drake_egg"),
            ),
            listOf(":saddle", "minecraft:", "a::b", "Minecraft:saddle", "minecraft:a b", "#a:b"),
        )
        checkType(
            values.tag,
            mapOf("#manna:open" to QTag("manna:open"), "#predator" to QTag("predator")),
            listOf("predator", "#", "#a b", "#Grain"),
        )
        checkType(
            values.color,
            mapOf(
                "#ff9f1a" to QColor(0xFFFF9F1A.toInt()),
                "#80ff9f1a" to QColor(0x80FF9F1A.toInt()),
                "#FFFFFF" to QColor(0xFFFFFFFF.toInt()),
                "#00000000" to QColor(0),
                "gold" to QColor(0xFFFFAA00.toInt()),
                "white" to QColor(0xFFFFFFFF.toInt()),
            ),
            listOf("#ff9f1", "#gggggg", "ff9f1a", "#", "gold ", "#ff9f1a1a1a"),
        )
        checkType(
            values.time,
            mapOf("18:00" to LocalTime.of(18, 0), "00:00" to LocalTime.MIDNIGHT, "23:59" to LocalTime.of(23, 59)),
            listOf("9:00", "24:00", "18:60", "18-00", "", "18:00:00"),
        )
        checkType(
            values.dayOfWeek,
            mapOf("SAT" to DayOfWeek.SATURDAY, "MON" to DayOfWeek.MONDAY, "SUN" to DayOfWeek.SUNDAY),
            listOf("sat", "Mond", "MONDAY", ""),
        )
    }

    @Test
    @Tag("R-VAL-06")
    fun `a list, a map and null are not a value of any type`() {
        val registry = ValueRegistry()
        val nodes = listOf(ListNode(emptyList(), POS), MapNode(emptyMap(), POS), ScalarNode("~", ScalarType.NULL, POS))

        registry.all.values.forEach { type ->
            nodes.forEach { node ->
                val result = type.outcome(node)
                result.value shouldBe null
                val diagnostic = result.diagnostics.single()
                diagnostic.code shouldBe DiagnosticCode.VALUE_TYPE
                diagnostic.pos shouldBe POS
                diagnostic.hint.orEmpty() shouldContain "for example"
            }
        }
    }

    @Test
    @Tag("R-VAL-01")
    fun `a value is written as the config writes it`() {
        values.integer.format(3) shouldBe "3"
        values.decimal.format(0.5) shouldBe "0.5"
        values.text.format("x") shouldBe "x"
        values.boolean.format(true) shouldBe "true"
        values.duration.format(QDuration(1_800)) shouldBe "90s"
        values.duration.format(QDuration(72_000)) shouldBe "1h"
        values.duration.format(QDuration(GAME_DAY_TICKS)) shouldBe "1gd"
        values.duration.format(QDuration.ZERO) shouldBe "0t"
        values.rate.format(Rate(4.0, QDuration(72_000))) shouldBe "4/h"
        values.ratio.format(Ratio(6.0, 4.0, "b")) shouldBe "6/4b"
        values.numberRange.format(QRange(3.0, 6.0)) shouldBe "3..6"
        values.durationRange.format(QRange(QDuration(16), QDuration(50))) shouldBe "16t..50t"
        values.distribution.format(Distribution.Normal(1.0, 0.1)) shouldBe "normal(1, 0.1)"
        values.distribution.format(Distribution.Uniform(2.0, 5.0)) shouldBe "uniform(2, 5)"
        values.distribution.format(Distribution.Weighted(mapOf("a" to 3.0, "b" to 1.0))) shouldBe "weighted{a: 3, b: 1}"
        values.chance.format(Chance(0.05)) shouldBe "0.05"
        values.id.format(QId("barrel", "minecraft")) shouldBe "minecraft:barrel"
        values.id.format(QId("plain")) shouldBe "plain"
        values.tag.format(QTag("manna:open")) shouldBe "#manna:open"
        values.color.format(QColor(0xFFFF9F1A.toInt())) shouldBe "#ff9f1a"
        values.color.format(QColor(0x80FF9F1A.toInt())) shouldBe "#80ff9f1a"
        values.time.format(LocalTime.of(18, 0)) shouldBe "18:00"
        values.dayOfWeek.format(DayOfWeek.SATURDAY) shouldBe "SAT"
    }

    @Test
    @Tag("R-VAL-01")
    fun `a formatted value parses back to itself`() {
        val random = SeededRandom(7)

        fun duration() = QDuration((random.nextDouble() * MAX_TICKS).toLong())

        fun period() = QDuration(1 + (random.nextDouble() * (MAX_TICKS - 1)).toLong())

        val durations =
            listOf(QDuration.ZERO, QDuration(1), QDuration(600), QDuration(MAX_TICKS)) + List(2_000) { duration() }
        durations.forEach { values.duration.parsed(values.duration.format(it)) shouldBe it }

        val amounts = listOf(0.0, 1.0, 1e-20, 1e30, Double.MAX_VALUE) + List(1_000) { random.nextDouble() * 1_000 }
        amounts.forEach { amount ->
            val rate = Rate(amount, period())
            values.rate.parsed(values.rate.format(rate)) shouldBe rate
        }

        val chances = listOf(Chance(0.0), Chance(1.0), Chance(0.005)) + List(1_000) { Chance(random.nextDouble()) }
        chances.forEach { values.chance.parsed(values.chance.format(it)) shouldBe it }

        repeat(1_000) {
            val from = random.nextDouble() * 200 - 100
            val to = from + random.nextDouble() * 100
            val range = QRange(from, to)
            values.numberRange.parsed(values.numberRange.format(range)) shouldBe range
        }
        repeat(500) {
            val first = duration()
            val second = duration()
            val range = QRange(minOf(first, second), maxOf(first, second))
            values.durationRange.parsed(values.durationRange.format(range)) shouldBe range
        }

        val colors =
            listOf(QColor(0), QColor(-1), QColor(0xFFFF9F1A.toInt())) +
                List(1_000) {
                    val raw = random.nextInt(Int.MAX_VALUE)
                    QColor(if (random.nextInt(2) == 0) raw else -raw - 1)
                }
        colors.forEach { values.color.parsed(values.color.format(it)) shouldBe it }
    }

    @Test
    @Tag("R-VAL-01")
    fun `a distribution is written back as it was read`() {
        val distributions =
            listOf(
                Distribution.Normal(1.0, 0.1),
                Distribution.Uniform(2.0, 5.0),
                Distribution.Weighted(mapOf("a" to 3.0, "b" to 1.0)),
            )

        distributions.forEach { values.distribution.parsed(values.distribution.format(it)) shouldBe it }
    }

    @Test
    @Tag("R-VAL-03")
    fun `a range that starts after its end is QL-CFG-023 at the value`() {
        val durations = values.durationRange.outcome("40s..20s")
        durations.value shouldBe null
        val order = durations.diagnostics.single()
        order.code shouldBe DiagnosticCode.RANGE_ORDER
        order.pos shouldBe POS
        order.message shouldContain "40s..20s"
        order.hint.orEmpty() shouldContain "for example"

        val numbers = values.numberRange.outcome("6..3")
        numbers.value shouldBe null
        numbers.diagnostics.single().code shouldBe DiagnosticCode.RANGE_ORDER
    }

    @Test
    @Tag("R-VAL-02")
    fun `a duration unit of the consumer is registered once`() {
        val registry = ValueRegistry()
        registry.registerDurationUnit("gd", GAME_DAY_TICKS)

        registry.duration.parsed("3gd") shouldBe QDuration(3 * GAME_DAY_TICKS)
        registry.duration.format(QDuration(GAME_DAY_TICKS)) shouldBe "1gd"
        values.duration.format(QDuration(GAME_DAY_TICKS)) shouldBe "1gd"

        val taken = shouldThrow<IllegalArgumentException> { registry.registerDurationUnit("gd", 1) }
        taken.message.orEmpty() shouldContain "gd"
        shouldThrow<IllegalArgumentException> { registry.registerDurationUnit("s", 1) }
        shouldThrow<IllegalArgumentException> { registry.registerDurationUnit("!", 1) }
        shouldThrow<IllegalArgumentException> { registry.registerDurationUnit("x", 0) }
    }

    @Test
    @Tag("R-VAL-02")
    fun `a ratio unit of the consumer is registered once`() {
        val registry = ValueRegistry()
        registry.ratio.outcome("6/4b").value shouldBe null
        registry.registerRatioUnit("b")

        registry.ratio.parsed("6/4b") shouldBe Ratio(6.0, 4.0, "b")
        shouldThrow<IllegalArgumentException> { registry.registerRatioUnit("b") }
        shouldThrow<IllegalArgumentException> { registry.registerRatioUnit("B") }
    }

    @Test
    @Tag("R-VAL-06")
    fun `a value type of the consumer is found by name`() {
        val registry = ValueRegistry()
        val type =
            object : ValueType<String> {
                override val name: String = "hex"
                override val schema: ValueSchema = ValueSchema("string", "A hexadecimal number such as 0x1A.")

                override fun parse(
                    node: RawNode,
                    sink: DiagnosticSink,
                ): String? = (node as? ScalarNode)?.value

                override fun format(value: String): String = value
            }

        registry.register(type)
        registry["hex"] shouldBe type
        registry["nope"] shouldBe null
        registry.all.keys.first() shouldBe "integer"
        shouldThrow<IllegalArgumentException> { registry.register(type) }.message.orEmpty() shouldContain "hex"
        registry.all.size shouldBe 21
    }

    @Test
    @Tag("R-VAL-01")
    fun `a duration keeps whole ticks and milliseconds`() {
        QDuration(20).millis shouldBe 1_000L
        QDuration.ofMillis(1_000) shouldBe QDuration(20)
        QDuration.ofMillis(0) shouldBe QDuration.ZERO
        (QDuration(2) > QDuration(1)) shouldBe true

        shouldThrow<IllegalArgumentException> { QDuration.ofMillis(75) }
        shouldThrow<IllegalArgumentException> { QDuration(-1) }
        shouldThrow<ArithmeticException> { QDuration(Long.MAX_VALUE).millis }
    }

    @Test
    @Tag("R-VAL-06")
    fun `a value that can never be right is refused by the constructor`() {
        shouldThrow<IllegalArgumentException> { Rate(-1.0, QDuration(1)) }
        shouldThrow<IllegalArgumentException> { Rate(Double.POSITIVE_INFINITY, QDuration(1)) }
        shouldThrow<IllegalArgumentException> { Rate(1.0, QDuration.ZERO) }
        shouldThrow<IllegalArgumentException> { Ratio(-1.0, 1.0, "b") }
        shouldThrow<IllegalArgumentException> { Ratio(1.0, 0.0, "b") }
        shouldThrow<IllegalArgumentException> { Chance(1.5) }
        shouldThrow<IllegalArgumentException> { QId("Bad", "ns") }
        shouldThrow<IllegalArgumentException> { QId("path", "Bad") }
        shouldThrow<IllegalArgumentException> { QTag("Bad") }
    }

    @Test
    @Tag("R-VAL-06")
    fun `a long wrong value is shortened in the message`() {
        val result = values.chance.outcome("x".repeat(10_000))

        val diagnostic = result.diagnostics.single()
        diagnostic.code shouldBe DiagnosticCode.VALUE_TYPE
        diagnostic.message.length shouldBeLessThan 200
        diagnostic.hint.shouldNotBeNull()
    }

    @Test
    @Tag("R-VAL-06")
    fun `the value examples of docs examples parse`() {
        val registry =
            ValueRegistry().apply {
                registerRatioUnit("b")
            }
        val file = "things/values.yml"
        val root = YamlLoader.load(file, FixtureLoader.text(file))
        root.diagnostics.shouldHaveNoDiagnostics()
        val samples = (root.root as MapNode)["samples"] as MapNode

        fun items(name: String): List<RawNode> = (samples[name] as ListNode).items

        items("duration").map { registry.duration.parsed(it) } shouldBe
            listOf(QDuration(20), QDuration(600), QDuration(108_000), QDuration(3_456_000))
        items("rate").map { registry.rate.parsed(it) } shouldBe
            listOf(Rate(6.0, QDuration(20)), Rate(4.0, QDuration(72_000)))
        registry.ratio.parsed(samples["ratio"]!!) shouldBe Ratio(6.0, 4.0, "b")
        registry.durationRange.parsed(items("range")[0]) shouldBe QRange(QDuration(16), QDuration(50))
        registry.numberRange.parsed(items("range")[1]) shouldBe QRange(3.0, 6.0)
        items("distribution").map { registry.distribution.parsed(it) } shouldBe
            listOf(
                Distribution.Normal(1.0, 0.1),
                Distribution.Uniform(2.0, 5.0),
                Distribution.Weighted(mapOf("a" to 3.0, "b" to 1.0)),
            )
        items("chance").map { registry.chance.parsed(it) } shouldBe listOf(Chance(0.05), Chance(0.05))
        items("id").map { registry.id.parsed(it) } shouldBe
            listOf(QId("barrel", "minecraft"), QId("dungeon_rare", "roseloot"), QId("plain"))
        registry.tag.parsed(samples["tag"]!!) shouldBe QTag("demo:open")
        items("color").map { registry.color.parsed(it) } shouldBe
            listOf(QColor(0xFFFF9F1A.toInt()), QColor(0x80FF9F1A.toInt()), QColor(0xFFFFAA00.toInt()))
        registry.time.parsed(samples["time"]!!) shouldBe LocalTime.of(18, 0)
        registry.dayOfWeek.parsed(samples["day"]!!) shouldBe DayOfWeek.SATURDAY
        items("strings_not_bools").map { registry.text.parsed(it) } shouldBe listOf("on", "off", "yes", "no")
    }
}
