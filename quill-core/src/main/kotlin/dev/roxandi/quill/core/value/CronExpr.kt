package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

private const val FIELD_COUNT = 5
private const val MINUTE_MAX = 59
private const val HOUR_MAX = 23
private const val MONTH_MAX = 12
private const val DAY_OF_WEEK_MAX = 7
private const val DAYS_IN_MONTH = 31
private const val DAYS_IN_WEEK = 7
private const val MAX_YEARS = 9L
private const val CRON_HINT =
    "for example: \"0 18 * * MON-FRI\" (minute, hour, day of month, month, day of week)"

// Satisfiability is checked from a fixed moment, so the same text is accepted or rejected on every machine.
private val VALIDATION_START: ZonedDateTime = ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)

private val WHITESPACE = Regex("""\s+""")

private val MONTH_NAMES =
    mapOf(
        "JAN" to Month.JANUARY.value,
        "FEB" to Month.FEBRUARY.value,
        "MAR" to Month.MARCH.value,
        "APR" to Month.APRIL.value,
        "MAY" to Month.MAY.value,
        "JUN" to Month.JUNE.value,
        "JUL" to Month.JULY.value,
        "AUG" to Month.AUGUST.value,
        "SEP" to Month.SEPTEMBER.value,
        "OCT" to Month.OCTOBER.value,
        "NOV" to Month.NOVEMBER.value,
        "DEC" to Month.DECEMBER.value,
    )

private val WEEKDAY_NAMES =
    mapOf(
        "MON" to DayOfWeek.MONDAY.value,
        "TUE" to DayOfWeek.TUESDAY.value,
        "WED" to DayOfWeek.WEDNESDAY.value,
        "THU" to DayOfWeek.THURSDAY.value,
        "FRI" to DayOfWeek.FRIDAY.value,
        "SAT" to DayOfWeek.SATURDAY.value,
        "SUN" to DayOfWeek.SUNDAY.value,
    )

private class FieldSpec(
    val label: String,
    val min: Int,
    val max: Int,
    val names: Map<String, Int> = emptyMap(),
    val normalize: (Int) -> Int = { it },
)

private val MINUTE_FIELD = FieldSpec("minute", 0, MINUTE_MAX)
private val HOUR_FIELD = FieldSpec("hour", 0, HOUR_MAX)
private val DAY_FIELD = FieldSpec("day of month", 1, DAYS_IN_MONTH)
private val MONTH_FIELD = FieldSpec("month", 1, MONTH_MAX, MONTH_NAMES)
private val WEEKDAY_FIELD =
    FieldSpec("day of week", 0, DAY_OF_WEEK_MAX, WEEKDAY_NAMES) { if (it == 0) DAY_OF_WEEK_MAX else it }

/**
 * A cron expression of five fields: minute, hour, day of month, month and day of week (R-VAL-04).
 *
 * Each field is a star, a value, a list `a,b`, a range `a-b`, or a star or range with a step `/n`; month and weekday
 * also take the names `JAN…DEC` and `MON…SUN`. A weekday is written `MON…SUN` or `1…7`, where `7` and `0` are Sunday.
 * When both the day of month and the day of week are restricted, a day matches either of them, as in crontab.
 *
 * @property minutes the minutes of the hour, `0…59`
 * @property hours the hours of the day, `0…23`
 * @property daysOfMonth the days of the month, `1…31`
 * @property months the months, `1…12` and `JAN…DEC`
 * @property daysOfWeek the days of the week, `1…7` and `MON…SUN`
 *
 * The sets are taken as given, so every value must lie within the range of its field; [parse] checks that.
 */
public data class CronExpr(
    public val minutes: Set<Int>,
    public val hours: Set<Int>,
    public val daysOfMonth: Set<Int>,
    public val months: Set<Int>,
    public val daysOfWeek: Set<Int>,
) {
    /**
     * The first moment strictly after [after] whose local time matches this expression.
     *
     * The zone of [after] is used. A local time skipped by a daylight saving change gives the first valid instant
     * after the gap, and a repeated local time gives its first occurrence.
     *
     * @throws IllegalStateException when no moment matches within nine years; [parse] rejects such expressions, so a
     * value that came from a config never throws
     */
    public fun next(after: ZonedDateTime): ZonedDateTime =
        search(after) ?: error("no moment matches ${format()} within $MAX_YEARS years after $after")

    /** Whether a moment strictly after [after] matches, looked for exactly as [next] does. */
    internal fun hasMoment(after: ZonedDateTime): Boolean = search(after) != null

    private fun search(after: ZonedDateTime): ZonedDateTime? {
        val sortedHours = hours.sorted()
        val sortedMinutes = minutes.sorted()
        var date = after.toLocalDate()
        val lastDate = date.plusYears(MAX_YEARS)
        while (!date.isAfter(lastDate)) {
            if (date.monthValue in months && matchesDay(date)) {
                findOn(date, after, sortedHours, sortedMinutes)?.let { return it }
            }
            date = date.plusDays(1)
        }
        return null
    }

    /** The expression in canonical form, such as `0,15,30,45 * * * *`; parsing it gives the same value. */
    public fun format(): String =
        listOf(minutes, hours, daysOfMonth, months, daysOfWeek)
            .joinToString(" ") { field -> field.sorted().joinToString(",") }

    public override fun toString(): String = format()

    private fun findOn(
        date: LocalDate,
        after: ZonedDateTime,
        sortedHours: List<Int>,
        sortedMinutes: List<Int>,
    ): ZonedDateTime? {
        for (hour in sortedHours) {
            for (minute in sortedMinutes) {
                val candidate = resolve(date.atTime(hour, minute), after.zone)
                if (candidate.isAfter(after)) return candidate
            }
        }
        return null
    }

    private fun matchesDay(date: LocalDate): Boolean {
        val dayOfMonth = date.dayOfMonth in daysOfMonth
        val dayOfWeek = date.dayOfWeek.value in daysOfWeek
        val everyDayOfMonth = daysOfMonth.size == DAYS_IN_MONTH
        val everyDayOfWeek = daysOfWeek.size == DAYS_IN_WEEK
        return when {
            everyDayOfMonth && everyDayOfWeek -> true
            everyDayOfMonth -> dayOfWeek
            everyDayOfWeek -> dayOfMonth
            else -> dayOfMonth || dayOfWeek
        }
    }

    // An overlap has two offsets and the earlier one is the first occurrence; a gap has none, so the transition
    // itself is the nearest following moment.
    private fun resolve(
        local: LocalDateTime,
        zone: ZoneId,
    ): ZonedDateTime {
        val rules = zone.rules
        val offsets = rules.getValidOffsets(local)
        return when (offsets.size) {
            0 -> rules.getTransition(local).instant.atZone(zone)
            else -> ZonedDateTime.of(local, zone)
        }
    }

    public companion object {
        /**
         * Reads a cron expression from a YAML node. A node that is not a single value is `QL-CFG-021`; an invalid
         * expression is `QL-CFG-024` at [node].
         */
        public fun parse(
            node: RawNode,
            sink: DiagnosticSink,
        ): CronExpr? =
            when {
                node is ScalarNode && node.type != ScalarType.NULL -> {
                    parse(node.value, node.pos, sink)
                }

                else -> {
                    val message = "expected a cron expression, got ${describe(node)}"
                    sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, node.pos, CRON_HINT))
                    null
                }
            }

        /**
         * Reads a cron expression from [text]. A malformed expression is reported as `QL-CFG-024` at [pos] and gives
         * null; parsing never throws (R-VAL-04).
         */
        public fun parse(
            text: String,
            pos: SourcePos,
            sink: DiagnosticSink,
        ): CronExpr? =
            try {
                parseText(text)
            } catch (e: InvalidCron) {
                sink.report(Diagnostic(DiagnosticCode.CRON, e.message, pos, CRON_HINT))
                null
            }

        private fun parseText(text: String): CronExpr {
            val parts = text.trim().split(WHITESPACE)
            if (parts.size != FIELD_COUNT) {
                throw InvalidCron("a cron expression has five fields: minute hour day-of-month month day-of-week")
            }
            val (minute, hour, day, month, weekday) = parts
            val expression =
                CronExpr(
                    minutes = parseField(minute, MINUTE_FIELD),
                    hours = parseField(hour, HOUR_FIELD),
                    daysOfMonth = parseField(day, DAY_FIELD),
                    months = parseField(month, MONTH_FIELD),
                    daysOfWeek = parseField(weekday, WEEKDAY_FIELD),
                )
            if (!expression.hasMoment(VALIDATION_START)) {
                throw InvalidCron("the expression matches no date within $MAX_YEARS years")
            }
            return expression
        }
    }
}

private class InvalidCron(
    override val message: String,
) : Exception(message)

private fun parseField(
    text: String,
    field: FieldSpec,
): Set<Int> {
    val values = sortedSetOf<Int>()
    for (part in text.split(',')) {
        if (part.isEmpty()) throw InvalidCron("${field.label} has an empty list item")
        values += parsePart(part, field)
    }
    return values
}

private fun parsePart(
    part: String,
    field: FieldSpec,
): Iterable<Int> {
    val slash = part.indexOf('/')
    val base = if (slash < 0) part else part.substring(0, slash)
    val stepText = if (slash < 0) null else part.substring(slash + 1)
    val step =
        if (stepText == null) {
            1
        } else {
            stepText.toIntOrNull() ?: throw InvalidCron("${field.label} step \"$stepText\" is not a number")
        }
    if (step <= 0) throw InvalidCron("${field.label} step must be positive, but was $step")
    return boundsOf(base, field).step(step).map(field.normalize)
}

private fun boundsOf(
    base: String,
    field: FieldSpec,
): IntRange =
    when {
        base == "*" -> {
            field.min..field.max
        }

        '-' !in base -> {
            valueOf(base, field).let { it..it }
        }

        else -> {
            val dash = base.indexOf('-')
            val from = valueOf(base.substring(0, dash), field)
            val to = valueOf(base.substring(dash + 1), field)
            if (from > to) throw InvalidCron("${field.label} range $from-$to ends before it starts")
            from..to
        }
    }

private fun valueOf(
    text: String,
    field: FieldSpec,
): Int {
    val number = field.names[text.uppercase()] ?: text.toIntOrNull() ?: throw noValue(field, text)
    if (number !in field.min..field.max) {
        throw InvalidCron("${field.label} $number is outside ${field.min}..${field.max}")
    }
    return field.normalize(number)
}

private fun noValue(
    field: FieldSpec,
    text: String,
) = InvalidCron("${field.label} has no value \"$text\"")
