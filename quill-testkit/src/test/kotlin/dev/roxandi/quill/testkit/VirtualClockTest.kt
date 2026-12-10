package dev.roxandi.quill.testkit

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Tag("L-03")
class VirtualClockTest {
    @Test
    fun `advance — moves milliseconds and ticks at twenty per second`() {
        val clock = VirtualClock()

        clock.advance(5.seconds)
        clock.nowMillis shouldBe 5_000L
        clock.ticks shouldBe 100L

        clock.advanceTicks(3)
        clock.nowMillis shouldBe 5_150L
        clock.ticks shouldBe 103L
    }

    @Test
    fun `setZoned — takes the moment and the zone`() {
        val clock = VirtualClock()
        val moment = ZonedDateTime.of(2026, 3, 29, 1, 30, 0, 0, ZoneId.of("Europe/Berlin"))

        clock.setZoned(moment)

        clock.zone shouldBe ZoneId.of("Europe/Berlin")
        clock.nowMillis shouldBe moment.toInstant().toEpochMilli()
    }

    @Test
    fun `start without a zone — UTC, so every machine runs the same`() {
        val clock = VirtualClock(startMillis = 7L)

        clock.zone shouldBe ZoneOffset.UTC
        clock.nowMillis shouldBe 7L
        clock.ticks shouldBe 0L
    }

    @Test
    fun `step backwards — rejected and the clock stays`() {
        val clock = VirtualClock(startMillis = 1_000L)

        shouldThrow<IllegalArgumentException> { clock.advanceTicks(-1) }
        shouldThrow<IllegalArgumentException> { clock.advance((-1).seconds) }
        shouldThrow<IllegalArgumentException> { clock.advance((-1).milliseconds) }
        clock.nowMillis shouldBe 1_000L
    }
}
