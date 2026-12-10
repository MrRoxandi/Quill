package dev.roxandi.quill.testkit

import dev.roxandi.quill.actions.ActionContext
import dev.roxandi.quill.actions.ActionHost
import dev.roxandi.quill.core.value.QDuration
import kotlin.time.Duration

/** One mechanic that [FakeActionHost] ran, with the arguments and the targets it was given. */
public data class Executed(
    public val mechanic: String,
    public val args: Map<String, Any>,
    public val targets: List<Any>,
)

/** One targeter that [FakeActionHost] resolved, with the arguments it was given. */
public data class Resolved(
    public val targeter: String,
    public val args: Map<String, Any>,
)

/**
 * An [ActionHost] for tests of `quill-actions`: it records every call, runs the delays of `schedule` on [clock], and
 * throws for a mechanic of [failing] so that a test can check that one failure does not break the list (R-ACT-09).
 */
public class FakeActionHost(
    private val clock: VirtualClock,
) : ActionHost {
    private val calls = ArrayList<Executed>()
    private val resolutions = ArrayList<Resolved>()
    private val pending = ArrayList<Pair<Long, () -> Unit>>()

    /** What [resolve] gives; empty means nobody to act on and the action is skipped (R-ACT-08). */
    public var targets: List<Any> = listOf("subject")

    /** The mechanics that throw instead of running. */
    public val failing: MutableSet<String> = HashSet()

    /** Every mechanic that ran, in the order it ran. */
    public val executed: List<Executed> get() = calls

    /** Every targeter that was resolved, in the order it was resolved. */
    public val resolved: List<Resolved> get() = resolutions

    /** How many delayed tasks wait for the clock. */
    public val scheduled: Int get() = pending.size

    override fun resolve(
        targeter: String,
        args: Map<String, Any>,
        ctx: ActionContext,
    ): List<Any> {
        resolutions += Resolved(targeter, args)
        return targets
    }

    override fun execute(
        mechanic: String,
        args: Map<String, Any>,
        targets: List<Any>,
        ctx: ActionContext,
    ) {
        if (mechanic in failing) throw IllegalStateException("$mechanic is made to fail")
        calls += Executed(mechanic, args, targets)
    }

    override fun schedule(
        delay: QDuration,
        task: () -> Unit,
    ) {
        pending += (clock.nowMillis + delay.millis) to task
    }

    /** Moves [clock] forward by [duration] and runs everything that is due, earliest first. */
    public fun advance(duration: Duration) {
        clock.advance(duration)
        runDue()
    }

    /** Moves [clock] forward by [ticks] and runs everything that is due, earliest first. */
    public fun advanceTicks(ticks: Long) {
        clock.advanceTicks(ticks)
        runDue()
    }

    private fun runDue() {
        while (true) {
            val due = pending.filter { it.first <= clock.nowMillis }.minByOrNull { it.first } ?: return
            pending.remove(due)
            due.second()
        }
    }
}
