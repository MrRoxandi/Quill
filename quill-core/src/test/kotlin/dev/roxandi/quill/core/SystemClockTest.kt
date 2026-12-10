package dev.roxandi.quill.core

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZoneOffset

@Tag("L-03")
class SystemClockTest {
    @Test
    fun `system clock — reads the real time and counts ticks`() {
        val clock = SystemClock(ZoneOffset.UTC)

        clock.zone shouldBe ZoneOffset.UTC
        (clock.nowMillis > 0L) shouldBe true
        clock.ticks shouldBe clock.nowMillis / MILLIS_PER_TICK
    }

    @Test
    fun `system clock without a zone — takes the zone of the machine`() {
        SystemClock().zone shouldBe ZoneId.systemDefault()
    }
}
