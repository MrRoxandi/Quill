package dev.roxandi.quill.core

import java.time.ZoneId

/** The clock of the machine; the only place in the library that reads the real time. */
public class SystemClock(
    /** The zone in which local times and cron expressions are evaluated. */
    override val zone: ZoneId = ZoneId.systemDefault(),
) : Clock {
    override val nowMillis: Long get() = System.currentTimeMillis()

    override val ticks: Long get() = nowMillis / MILLIS_PER_TICK
}
