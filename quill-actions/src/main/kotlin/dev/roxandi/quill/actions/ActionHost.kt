package dev.roxandi.quill.actions

import dev.roxandi.quill.expr.ExprContext
import java.time.Duration

/**
 * What one run of a handler knows (R-ACT-06, R-ACT-07): the event that fired and the values its variables have.
 */
public class ActionContext(
    /** The name of the event that fired; [ActionRuntime.run] of a [HandlerSet] runs only its handlers. */
    public val event: String,
    /** The variables of the conditions, the substitutions and the draws of `random` and `chance`. */
    public val expr: ExprContext,
)

/**
 * Everything an action needs from its consumer (R-ACT-08). Delays and threads are the concern of the host: the library
 * only asks for them, so that a server tick, a scheduler or a test's virtual time all work the same way.
 */
public interface ActionHost {
    /**
     * The subjects of [targeter] with its [args]. An empty list means nobody to act on, and the runtime skips the
     * action without an error (R-ACT-08).
     */
    public fun resolve(
        targeter: String,
        args: Map<String, Any>,
        ctx: ActionContext,
    ): List<Any>

    /**
     * Runs [mechanic] on [targets]; an empty list means the subject of the event, which the host knows itself. A
     * `Throwable` of this call is caught by the runtime and reported as `QL-ACT-020` (R-ACT-09).
     */
    public fun execute(
        mechanic: String,
        args: Map<String, Any>,
        targets: List<Any>,
        ctx: ActionContext,
    )

    /**
     * Runs [task] after [delay]; the host chooses the thread and the clock, and never runs it earlier. A delay may be
     * shorter than a tick, such as `120ms` (R-ACT-02): a host that counts in ticks rounds it up.
     */
    public fun schedule(
        delay: Duration,
        task: () -> Unit,
    )
}
