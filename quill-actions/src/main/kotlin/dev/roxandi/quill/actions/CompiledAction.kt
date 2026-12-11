package dev.roxandi.quill.actions

import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.expr.CompiledExpr
import java.time.Duration

/** One word of an action string with its arguments, already checked against the registry (R-ACT-01). */
public class CompiledCall(
    /** The registered name of the mechanic, the targeter or the event. */
    public val name: String,
    /** The arguments by name; a text argument may still hold the `{variable}` substitutions of R-ACT-07. */
    public val args: Map<String, Any>,
    /** Where the word is written. */
    public val pos: SourcePos,
)

/** One choice of a `random` or a `chance`: how likely it is and what it runs (R-ACT-03). */
public class ActionBranch(
    /** The relative weight, `1.0` for a choice without one; zero never runs. */
    public val weight: Double,
    /** The actions of the choice. */
    public val actions: List<CompiledAction>,
)

/**
 * One action of an action list (R-ACT-02): a mechanic, optionally with a targeter, a condition and a delay.
 *
 * A flow of R-ACT-03 is the same type: its [mechanic] is named after the flow (`sequence`, `random`, `chance`, `repeat`
 * or `if`), the choices are its [branches], and the `else` of an `if` is [otherwise].
 *
 * A `repeat` is unrolled at load, up to a hundred turns: every turn is a copy of the body that is [delay] later, so the
 * runtime keeps no counter of its own.
 */
public class CompiledAction(
    /** The mechanic, or the flow that holds [branches]. */
    public val mechanic: CompiledCall,
    /** The subjects of the action; null means the subject of the event itself (R-ACT-08). */
    public val targeter: CompiledCall?,
    /** The `?condition` of the action; null means it always runs. */
    public val condition: CompiledExpr<Boolean>?,
    /** The `~delay` of the action, or null when it runs at once. */
    public val delay: Duration?,
    /** Where the action starts. */
    public val pos: SourcePos,
    /** The choices of a flow, in the order of the file. */
    public val branches: List<ActionBranch> = emptyList(),
    /** The `else` of an `if`: it runs when [condition] is false (R-ACT-03). */
    public val otherwise: List<CompiledAction> = emptyList(),
) {
    /**
     * The same action [extra] milliseconds later; a flow keeps its branches, so a turn of `repeat` moves the whole
     * body.
     */
    internal fun later(extra: Long): CompiledAction {
        if (extra == 0L) return this
        return CompiledAction(
            mechanic,
            targeter,
            condition,
            Duration.ofMillis((delay?.toMillis() ?: 0L) + extra),
            pos,
            branches,
            otherwise,
        )
    }
}

/** The actions of one event of the `on:` block (R-ACT-05). */
public class Handler(
    /** The event and its arguments. */
    public val event: CompiledCall,
    /** The actions it runs, in the order of the file. */
    public val actions: List<CompiledAction>,
)

/** The compiled `on:` block: the handlers of every event, in the order of the file (R-ACT-05). */
public class HandlerSet(
    handlers: List<Handler>,
) {
    /** Every handler by the event it listens to. */
    public val handlers: List<Handler> = handlers.toList()

    private val byEvent: Map<String, List<Handler>> = handlers.groupBy { it.event.name }

    /**
     * The handlers of the event named [event], in the order of the file. Handlers are selected by the event name only:
     * an `on:` block may hold several handlers of one event with different arguments, such as `tick{every=1s}` and
     * `tick{every=60s}`, and all of them are returned. A consumer that needs one of them picks it by its
     * `Handler.event.args` and runs that handler's [Handler.actions] itself; [ActionRuntime.run] runs all of them.
     */
    public fun of(event: String): List<Handler> = byEvent[event].orEmpty()
}
