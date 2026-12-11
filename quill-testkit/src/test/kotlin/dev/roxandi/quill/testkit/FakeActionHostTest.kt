package dev.roxandi.quill.testkit

import dev.roxandi.quill.actions.ActionContext
import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.expr.ExprContext
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds

class FakeActionHostTest {
    private val clock = VirtualClock()
    private val host = FakeActionHost(clock)
    private val context: ActionContext = ActionContext("start", EmptyContext)

    @Test
    fun `a mechanic — it is recorded with its arguments and targets`() {
        host.execute("say", mapOf("text" to "hi"), listOf("Ann"), context)

        host.executed.single().mechanic shouldBe "say"
        host.executed.single().args shouldBe mapOf("text" to "hi")
        host.executed.single().targets shouldBe listOf("Ann")
    }

    @Test
    fun `a targeter — it gives the targets of the host and is recorded`() {
        host.targets = listOf("Ann", "Bob")

        host.resolve("here", mapOf("r" to 4.0), context) shouldBe listOf("Ann", "Bob")
        host.resolved.single() shouldBe Resolved("here", mapOf("r" to 4.0))
    }

    @Test
    fun `a mechanic of the failing set — it throws and is not recorded`() {
        host.failing += "say"

        assertThrows(IllegalStateException::class.java) {
            host.execute("say", emptyMap(), emptyList(), context)
        }
        host.executed.shouldBeEmpty()
    }

    @Test
    fun `a delay — it runs when the clock reaches it, earliest first`() {
        val ran = ArrayList<String>()
        host.schedule(java.time.Duration.ofMillis(2 * 50L)) { ran += "second" }
        host.schedule(java.time.Duration.ofMillis(1 * 50L)) { ran += "first" }

        host.scheduled shouldBe 2
        host.advanceTicks(0)
        ran.shouldBeEmpty()

        host.advance(100.milliseconds)

        ran shouldBe listOf("first", "second")
        host.scheduled shouldBe 0
        clock.nowMillis shouldBe 100
    }

    @Test
    fun `a delay of a task that schedules another — it runs at its own time`() {
        val ran = ArrayList<String>()
        host.schedule(java.time.Duration.ofMillis(1 * 50L)) {
            ran += "one"
            host.schedule(java.time.Duration.ofMillis(1 * 50L)) { ran += "two" }
        }

        host.advanceTicks(1)
        ran shouldBe listOf("one")

        host.advanceTicks(1)
        ran shouldBe listOf("one", "two")
    }

    private object EmptyContext : ExprContext {
        override val random = SeededRandom(1)

        override fun value(
            name: String,
            args: List<Any>,
        ): Any? = null
    }
}
