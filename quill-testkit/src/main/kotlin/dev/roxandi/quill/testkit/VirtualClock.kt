package dev.roxandi.quill.testkit

import dev.roxandi.quill.core.Clock
import dev.roxandi.quill.core.MILLIS_PER_TICK
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.time.Duration

/**
 * A clock that moves only when a test tells it to; the zone does not follow the machine either.
 *
 * @param startMillis the initial moment, in milliseconds since the epoch
 * @param zone the initial zone, UTC by default so that a test runs the same on every machine
 */
public class VirtualClock(
    startMillis: Long = 0L,
    zone: ZoneId = ZoneOffset.UTC,
) : Clock {
    public override var nowMillis: Long = startMillis
        private set

    public override var zone: ZoneId = zone
        private set

    public override val ticks: Long get() = nowMillis / MILLIS_PER_TICK

    /** Moves the clock forward; a sub-millisecond part is dropped and a negative [duration] is rejected. */
    public fun advance(duration: Duration) {
        require(!duration.isNegative()) { "time cannot go back: $duration" }
        nowMillis += duration.inWholeMilliseconds
    }

    /** Moves the clock forward by [ticks] game ticks, twenty per second. */
    public fun advanceTicks(ticks: Long) {
        require(ticks >= 0) { "time cannot go back: $ticks ticks" }
        nowMillis += ticks * MILLIS_PER_TICK
    }

    /** Jumps to [moment] and takes its zone, for a test that starts at a given local time. */
    public fun setZoned(moment: ZonedDateTime) {
        nowMillis = moment.toInstant().toEpochMilli()
        zone = moment.zone
    }
}
