package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalTime

private val WINDOW_POS = SourcePos("drops/horse.yml", 3, 9)

private fun window(text: String): TimeWindow =
    requireNotNull(TimeWindow.parse(text, WINDOW_POS, DiagnosticSink())) { "cannot parse $text" }

private fun contains(
    text: String,
    time: String,
): Boolean = window(text).contains(LocalTime.parse(time))

@Tag("R-VAL-05")
@Tag("R-VAL-01")
class TimeWindowTest {
    @Test
    fun `the start is included and the end is not — only the start is inside`() {
        contains("09:00-12:00", "09:00") shouldBe true
        contains("09:00-12:00", "11:59:59") shouldBe true
        contains("09:00-12:00", "12:00") shouldBe false
        contains("09:00-12:00", "08:59:59") shouldBe false
    }

    @Test
    fun `a window over midnight — the evening and the night are inside, the morning after the end is not`() {
        contains("22:00-02:00", "22:00") shouldBe true
        contains("22:00-02:00", "23:30") shouldBe true
        contains("22:00-02:00", "00:00") shouldBe true
        contains("22:00-02:00", "01:59:59") shouldBe true
        contains("22:00-02:00", "02:00") shouldBe false
        contains("22:00-02:00", "21:59:59") shouldBe false
        contains("22:00-02:00", "12:00") shouldBe false
    }

    @Test
    fun `a window with equal ends — an empty window`() {
        contains("00:00-00:00", "00:00") shouldBe false
        contains("00:00-00:00", "12:00") shouldBe false
    }

    @Test
    fun `a formatted window parsed back — the same value`() {
        listOf("22:00-02:00", "09:05-17:45", "00:00-23:59").forEach { text ->
            withClue(text) {
                val parsed = window(text)
                TimeWindow.parse(parsed.format(), WINDOW_POS, DiagnosticSink()) shouldBe parsed
                parsed.format() shouldBe text
            }
        }
    }

    @Test
    fun `an invalid time window — QL-CFG-021 at the node with a hint`() {
        val cases =
            listOf(
                "22:00",
                "2200-0200",
                "25:00-02:00",
                "22:60-02:00",
                "aa:00-02:00",
                "22:aa-02:00",
                "22:00-02:00-03:00",
            )
        for (text in cases) {
            withClue(text) {
                val sink = DiagnosticSink()

                TimeWindow.parse(ScalarNode(text, ScalarType.STRING, WINDOW_POS), sink) shouldBe null

                val diagnostic = sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021")
                diagnostic.pos shouldBe WINDOW_POS
                diagnostic.severity shouldBe Severity.ERROR
                diagnostic.hint shouldNotBe null
                diagnostic.hint shouldContain "22:00-02:00"
            }
        }
    }

    @Test
    fun `a time window that is not one value — QL-CFG-021 at the node`() {
        val sink = DiagnosticSink()

        TimeWindow.parse(MapNode(emptyMap(), WINDOW_POS), sink) shouldBe null

        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", line = 3, column = 9)
    }

    @Test
    fun `a time window read from a scalar node — the window of the node text`() {
        val node = ScalarNode("22:00-02:00", ScalarType.STRING, WINDOW_POS)

        TimeWindow.parse(node, DiagnosticSink()) shouldBe TimeWindow(LocalTime.of(22, 0), LocalTime.of(2, 0))
    }
}
