package dev.roxandi.quill.actions

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.RandomSource
import dev.roxandi.quill.expr.test

// A `{name}` of a text argument; `${…}` belongs to the templates of R-CFG-05, so `$` before the brace is not one.
internal val PLACEHOLDER = Regex("""(?<!\$)\{([A-Za-z_][A-Za-z0-9_.]*)}""")

/**
 * Runs compiled actions (R-ACT-08, R-ACT-09) through an [ActionHost]. It keeps nothing between calls, so one instance
 * serves many threads and many subjects at once.
 */
public class ActionRuntime(
    /** Receives `QL-ACT-020` of a mechanic that threw. It may be called from any thread the host schedules on. */
    private val warn: (Diagnostic) -> Unit,
) {
    /**
     * Runs the handlers of the event of [ctx] and nothing else (R-ACT-05). Handlers are selected by event name only, so
     * every handler of that name runs, whatever its arguments; a consumer that needs to choose one selects it by
     * `Handler.event.args` and calls [run] with that handler's actions (see [HandlerSet.of]).
     */
    public fun run(
        plan: HandlerSet,
        ctx: ActionContext,
        host: ActionHost,
    ) {
        plan.of(ctx.event).forEach { run(it.actions, ctx, host) }
    }

    /**
     * Runs one action list in order. An action with a delay is handed to the host and does not hold the rest of the
     * list (R-ACT-08).
     */
    public fun run(
        actions: List<CompiledAction>,
        ctx: ActionContext,
        host: ActionHost,
    ) {
        actions.forEach { start(it, ctx, host) }
    }

    private fun start(
        action: CompiledAction,
        ctx: ActionContext,
        host: ActionHost,
    ) {
        val delay = action.delay
        if (delay != null && delay.ticks > 0L) {
            host.schedule(delay) { perform(action, ctx, host) }
        } else {
            perform(action, ctx, host)
        }
    }

    @Suppress("ReturnCount")
    private fun perform(
        action: CompiledAction,
        ctx: ActionContext,
        host: ActionHost,
    ) {
        val condition = action.condition
        if (condition != null && !condition.test(ctx.expr)) {
            run(action.otherwise, ctx, host)
            return
        }
        if (action.branches.isNotEmpty()) {
            pick(action.branches, ctx.expr.random)?.let { run(it.actions, ctx, host) }
            return
        }
        val targeter = action.targeter
        val targets =
            if (targeter == null) {
                emptyList()
            } else {
                host.resolve(targeter.name, arguments(targeter, ctx), ctx)
            }
        // Nobody to act on is not an error (R-ACT-08); without a targeter the host acts on the subject of the event.
        if (targeter != null && targets.isEmpty()) return
        execute(action, ctx, targets, host)
    }

    // One mechanic that throws must not take the rest of the list with it (R-ACT-09).
    @Suppress("TooGenericExceptionCaught")
    private fun execute(
        action: CompiledAction,
        ctx: ActionContext,
        targets: List<Any>,
        host: ActionHost,
    ) {
        try {
            host.execute(action.mechanic.name, arguments(action.mechanic, ctx), targets, ctx)
        } catch (e: Exception) {
            val cause = generateSequence<Throwable>(e) { it.cause }.last()
            val reason = cause.message ?: cause.javaClass.simpleName
            val message = "mechanic \"${action.mechanic.name}\" at ${action.mechanic.pos} failed: $reason"
            val clean = message.map { if (it.isISOControl()) ' ' else it }.joinToString("")
            warn(Diagnostic(DiagnosticCode.ACTION_FAILED, clean, action.mechanic.pos))
        }
    }

    // A weight is relative to the sum, so a list of weights needs no percentages; a zero weight never runs.
    @Suppress("ReturnCount")
    private fun pick(
        branches: List<ActionBranch>,
        random: RandomSource,
    ): ActionBranch? {
        val single = branches.singleOrNull()?.takeIf { it.weight > 0.0 }
        if (single != null) return single
        val total = branches.sumOf { it.weight }
        if (total <= 0.0) return null
        var roll = random.nextDouble() * total
        for (branch in branches) {
            roll -= branch.weight
            if (roll < 0.0) return branch
        }
        return null
    }

    // The values of a call with the `{variable}` of their texts resolved (R-ACT-07); a name the host has no value for
    // stays as written, so a message keeps what the author typed.
    private fun arguments(
        call: CompiledCall,
        ctx: ActionContext,
    ): Map<String, Any> {
        if (call.args.isEmpty()) return emptyMap()
        return call.args.mapValues { (_, value) -> substitute(value, ctx) }
    }

    private fun substitute(
        value: Any,
        ctx: ActionContext,
    ): Any {
        if (value !is String) return value
        return PLACEHOLDER.replace(value) { match ->
            val name = match.groupValues[1]
            val resolved = ctx.expr.value(name, emptyList())
            resolved?.toString() ?: match.value
        }
    }
}
