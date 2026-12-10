package dev.roxandi.quill.core

import java.time.ZoneId

/** Milliseconds in one tick: twenty ticks per second, the base unit of a duration (docs/SPEC.md §4). */
public const val MILLIS_PER_TICK: Long = 50L

/**
 * The single source of time for the library and its consumers; nothing else reads the system time.
 *
 * A consumer that needs another notion of time (server ticks, a paused world) implements this
 * interface and passes it down.
 */
public interface Clock {
    /** Milliseconds since the Unix epoch. */
    public val nowMillis: Long

    /** The zone in which local times and cron expressions are evaluated. */
    public val zone: ZoneId

    /** Whole ticks elapsed, twenty per second. */
    public val ticks: Long
}
