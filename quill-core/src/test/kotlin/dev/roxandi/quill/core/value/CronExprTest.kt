package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.testkit.shouldHaveDiagnostic
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

private val POS = SourcePos("drops/horse.yml", 7, 11)

private fun moment(
    zone: String,
    text: String,
): ZonedDateTime = ZonedDateTime.of(LocalDateTime.parse(text), ZoneId.of(zone))

private fun cron(expression: String): CronExpr =
    requireNotNull(CronExpr.parse(expression, POS, DiagnosticSink())) { "cannot parse $expression" }

private fun assertNext(
    expression: String,
    after: ZonedDateTime,
    expected: ZonedDateTime,
) {
    withClue("$expression after $after") { cron(expression).next(after) shouldBe expected }
}

private fun invalid(expression: String): Diagnostic {
    val sink = DiagnosticSink()
    CronExpr.parse(ScalarNode(expression, ScalarType.STRING, POS), sink) shouldBe null
    return sink.diagnostics.shouldHaveDiagnostic("QL-CFG-024")
}

@Tag("R-VAL-04")
@Tag("R-VAL-01")
class CronExprTest {
    @Test
    fun `the next moment of a cron expression — the expected date in the zone of after`() {
        assertNext("* * * * *", moment("UTC", "2026-12-10T12:34:56"), moment("UTC", "2026-12-10T12:35:00"))
        assertNext("0 * * * *", moment("UTC", "2026-12-10T12:00:00"), moment("UTC", "2026-12-10T13:00:00"))
        assertNext("0 0 * * *", moment("UTC", "2026-12-10T00:00:00"), moment("UTC", "2026-12-11T00:00:00"))
        assertNext("0 12 15 * *", moment("UTC", "2026-12-10T13:00:00"), moment("UTC", "2026-12-15T12:00:00"))
        assertNext("0 0 1 JAN *", moment("UTC", "2026-06-01T00:00:00"), moment("UTC", "2027-01-01T00:00:00"))
        assertNext("0 0 * * 0", moment("UTC", "2026-12-11T12:00:00"), moment("UTC", "2026-12-13T00:00:00"))
        assertNext("0 0 * * 7", moment("UTC", "2026-12-11T12:00:00"), moment("UTC", "2026-12-13T00:00:00"))
        assertNext("30 4 1,15 * *", moment("UTC", "2026-12-02T00:00:00"), moment("UTC", "2026-12-15T04:30:00"))
    }

    @Test
    fun `lists, ranges, steps and names — the next matching moment`() {
        assertNext("*/15 * * * *", moment("UTC", "2026-12-10T12:07:30"), moment("UTC", "2026-12-10T12:15:00"))
        assertNext("*/15 * * * *", moment("UTC", "2026-12-10T12:45:00"), moment("UTC", "2026-12-10T13:00:00"))
        assertNext("10-20/5 * * * *", moment("UTC", "2026-12-10T12:00:00"), moment("UTC", "2026-12-10T12:10:00"))
        assertNext("5,35 * * * *", moment("UTC", "2026-12-10T12:20:00"), moment("UTC", "2026-12-10T12:35:00"))
        assertNext("0 18 * * FRI", moment("UTC", "2026-12-10T19:00:00"), moment("UTC", "2026-12-11T18:00:00"))
        assertNext("0 18 * * MON-FRI", moment("UTC", "2026-12-11T19:00:00"), moment("UTC", "2026-12-14T18:00:00"))
        assertNext("0 18 * * SAT,SUN", moment("UTC", "2026-12-10T00:00:00"), moment("UTC", "2026-12-12T18:00:00"))
        assertNext("0 0 1 JAN-MAR *", moment("UTC", "2026-02-01T00:00:00"), moment("UTC", "2026-03-01T00:00:00"))
    }

    @Test
    fun `the last day of February — the 28th in a common year and the 29th in a leap year`() {
        assertNext("0 0 28 2 *", moment("UTC", "2026-02-01T00:00:00"), moment("UTC", "2026-02-28T00:00:00"))
        assertNext("0 0 29 2 *", moment("UTC", "2026-03-01T00:00:00"), moment("UTC", "2028-02-29T00:00:00"))
        assertNext("0 0 31 * *", moment("UTC", "2026-04-30T00:00:00"), moment("UTC", "2026-05-31T00:00:00"))
    }

    @Test
    fun `two restricted day fields — a day that matches either of them`() {
        // The 1st of December is a Tuesday and already passed at 00:00, so the next match is a Monday.
        assertNext("0 0 1 * MON", moment("UTC", "2026-12-01T00:00:00"), moment("UTC", "2026-12-07T00:00:00"))
        assertNext("0 0 13 * FRI", moment("UTC", "2026-12-10T00:00:00"), moment("UTC", "2026-12-11T00:00:00"))
    }

    @Test
    fun `a skipped hour in Berlin — the first instant after the gap`() {
        assertNext(
            "30 2 * * *",
            moment("Europe/Berlin", "2026-03-29T01:30"),
            moment("Europe/Berlin", "2026-03-29T03:00"),
        )
    }

    @Test
    fun `a skipped hour in New York — the first instant after the gap`() {
        assertNext(
            "30 2 * * *",
            moment("America/New_York", "2026-03-08T01:00"),
            moment("America/New_York", "2026-03-08T03:00"),
        )
    }

    @Test
    fun `a repeated hour in Berlin — its first occurrence`() {
        assertNext(
            "30 2 * * *",
            moment("Europe/Berlin", "2026-10-24T23:00"),
            moment("Europe/Berlin", "2026-10-25T02:30"),
        )
    }

    @Test
    fun `the first occurrence of a repeated hour has passed — the next day`() {
        assertNext(
            "30 2 * * *",
            moment("Europe/Berlin", "2026-10-25T02:30"),
            moment("Europe/Berlin", "2026-10-26T02:30"),
        )
        assertNext(
            "30 2 * * *",
            moment("Europe/Berlin", "2026-10-25T02:45"),
            moment("Europe/Berlin", "2026-10-26T02:30"),
        )
    }

    @Test
    fun `a repeated hour in New York — its first occurrence, then the next day`() {
        assertNext(
            "30 1 * * *",
            moment("America/New_York", "2026-11-01T00:30"),
            moment("America/New_York", "2026-11-01T01:30"),
        )
        assertNext(
            "30 1 * * *",
            moment("America/New_York", "2026-11-01T01:30"),
            moment("America/New_York", "2026-11-02T01:30"),
        )
    }

    @Test
    fun `a moment that matches already — next is strictly after it`() {
        cron("* * * * *").next(moment("UTC", "2026-12-10T12:35:00")) shouldBe moment("UTC", "2026-12-10T12:36:00")
        cron("0 0 * * *").next(moment("UTC", "2026-12-10T00:00:00")) shouldBe moment("UTC", "2026-12-11T00:00:00")
    }

    @Test
    fun `a formatted expression parsed back — the same value`() {
        listOf("*/15 * * * *", "0 18 * * MON-FRI", "10-20/5 1-5 1,15 JAN-MAR *").forEach { expression ->
            withClue(expression) {
                val parsed = cron(expression)
                CronExpr.parse(parsed.format(), POS, DiagnosticSink()) shouldBe parsed
            }
        }
    }

    @Test
    fun `an invalid cron expression — QL-CFG-024 at the node with a hint`() {
        val cases =
            listOf("0 18 * *", "0 18 * * * *", "60 * * * *", "0 18 20-10 * *", "0 18 * * FUNDAY", "*/0 * * * *")
        for (expression in cases + "*/x * * * *") {
            withClue(expression) {
                val diagnostic = invalid(expression)
                diagnostic.pos shouldBe POS
                diagnostic.severity shouldBe Severity.ERROR
                diagnostic.hint shouldNotBe null
                diagnostic.hint shouldContain "0 18 * * MON-FRI"
            }
        }
    }

    @Test
    fun `the message of an invalid field — names the field and the problem`() {
        invalid("60 * * * *").message shouldBe "minute 60 is outside 0..59"
        invalid("0 18 20-10 * *").message shouldBe "day of month range 20-10 ends before it starts"
        invalid("0 18 * * FUNDAY").message shouldBe "day of week has no value \"FUNDAY\""
    }

    @Test
    fun `a cron expression that is not one value — QL-CFG-021 at the node`() {
        val sink = DiagnosticSink()

        CronExpr.parse(ListNode(emptyList(), POS), sink) shouldBe null

        sink.diagnostics.shouldHaveDiagnostic("QL-CFG-021", line = 7, column = 11)
    }

    @Test
    fun `an expression that never matches — no moment within nine years`() {
        shouldThrow<IllegalStateException> {
            cron("0 0 31 2 *").next(moment("UTC", "2026-01-01T00:00:00"))
        }
    }
}
