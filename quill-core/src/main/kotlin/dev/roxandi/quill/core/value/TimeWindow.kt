package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos
import java.time.LocalTime

private const val HOUR_MAX = 23
private const val MINUTE_MAX = 59
private const val WINDOW_HINT = "write a window such as \"22:00-02:00\", where the start is included and the end is not"

/**
 * A part of the day written `HH:mm-HH:mm` (R-VAL-05). The start is included and the end is excluded; a window whose
 * end is before its start wraps over midnight, so `22:00-02:00` contains both `23:30` and `01:00`.
 *
 * @property start the first moment of the window
 * @property end the first moment after the window; equal to [start] for an empty window
 */
public data class TimeWindow(
    public val start: LocalTime,
    public val end: LocalTime,
) {
    /** Whether [time] is inside the window. A window with equal ends contains no moment. */
    public fun contains(time: LocalTime): Boolean =
        if (start <= end) {
            time >= start && time < end
        } else {
            time >= start || time < end
        }

    /** The window in the canonical form `HH:mm-HH:mm`; parsing it gives the same value. */
    public fun format(): String = "${formatTime(start)}-${formatTime(end)}"

    public override fun toString(): String = format()

    public companion object {
        /**
         * Reads a time window from a YAML node. A node that is not a single value, or a text that is not a window, is
         * `QL-CFG-021` at [node].
         */
        public fun parse(
            node: RawNode,
            sink: DiagnosticSink,
        ): TimeWindow? =
            when (node) {
                is ScalarNode -> {
                    parse(node.value, node.pos, sink)
                }

                else -> {
                    val message = "a time window must be one value"
                    sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, node.pos, WINDOW_HINT))
                    null
                }
            }

        /**
         * Reads a time window from [text]. A malformed window is reported as `QL-CFG-021` at [pos] and gives null;
         * parsing never throws (R-VAL-05).
         */
        public fun parse(
            text: String,
            pos: SourcePos,
            sink: DiagnosticSink,
        ): TimeWindow? =
            try {
                parseText(text)
            } catch (e: InvalidWindow) {
                val message = e.message ?: "invalid time window"
                sink.report(Diagnostic(DiagnosticCode.VALUE_TYPE, message, pos, WINDOW_HINT))
                null
            }

        private fun parseText(text: String): TimeWindow {
            val parts = text.split('-')
            if (parts.size != 2) throw InvalidWindow(text)
            return TimeWindow(timeOf(parts[0], text), timeOf(parts[1], text))
        }

        private fun timeOf(
            part: String,
            text: String,
        ): LocalTime {
            val colon = part.indexOf(':')
            val hour = if (colon < 0) null else part.substring(0, colon).toIntOrNull()
            val minute = if (colon < 0) null else part.substring(colon + 1).toIntOrNull()
            if (hour == null || minute == null) throw InvalidWindow(text)
            if (hour !in 0..HOUR_MAX || minute !in 0..MINUTE_MAX) throw InvalidWindow(text)
            return LocalTime.of(hour, minute)
        }
    }
}

private class InvalidWindow(
    text: String,
) : Exception("a time window must be HH:mm-HH:mm, but was \"$text\"")

private fun formatTime(time: LocalTime): String =
    "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
