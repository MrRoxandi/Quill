package dev.roxandi.quill.core.value

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode

/** A cron expression as a value type of [ValueRegistry], such as `0 18 * * FRI` (R-VAL-04). */
public object CronValueType : ValueType<CronExpr> {
    override val name: String = "cron"

    override val schema: ValueSchema =
        ValueSchema("string", "A cron expression of five fields: minute hour day-of-month month day-of-week.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): CronExpr? = CronExpr.parse(node, sink)

    override fun format(value: CronExpr): String = value.format()
}

/** A window of the day as a value type of [ValueRegistry], such as `22:00-02:00` (R-VAL-05). */
public object TimeWindowValueType : ValueType<TimeWindow> {
    override val name: String = "time-window"

    override val schema: ValueSchema =
        ValueSchema("string", "A part of the day written HH:mm-HH:mm; the start is included and the end is not.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): TimeWindow? = TimeWindow.parse(node, sink)

    override fun format(value: TimeWindow): String = value.format()
}
