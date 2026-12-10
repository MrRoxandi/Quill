package dev.roxandi.quill.actions

import dev.roxandi.quill.core.Clock
import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.expr.CompiledExpr
import dev.roxandi.quill.expr.DurationUnit
import dev.roxandi.quill.expr.ExprScope
import dev.roxandi.quill.expr.ExpressionCompiler

/**
 * Compiles action strings (R-ACT-02), the flows of R-ACT-03 and the `on:` blocks of R-ACT-05 into [HandlerSet]s.
 *
 * The conditions, the arguments and the substitutions see the variables of [scope]; inside an `on:` block they see the
 * variables the event declares too (R-ACT-06). Compilation is a setup step, not thread safe; the result is immutable
 * and safe to run from any thread.
 *
 * @param values the value types of the consumer, used for the delays, the chances and the weights of a flow
 * @param durations the base unit of a duration inside an expression (R-EXP-01)
 * @param warn receives the failures of the conditions at evaluation, like [ExpressionCompiler] (R-EXP-06)
 */
public class ActionCompiler(
    private val registry: ActionRegistry,
    private val scope: ExprScope,
    private val values: ValueRegistry,
    private val clock: Clock,
    private val durations: DurationUnit = DurationUnit.TICKS,
    private val warn: (Diagnostic) -> Unit,
) {
    private val scopes = LinkedHashMap<String, ExprScope>()
    private val expressions = LinkedHashMap<String, ExpressionCompiler>()

    /** The compiled `on:` block; an event that does not compile is left out, and the reason is in [diagnostics]. */
    public fun compile(
        node: RawNode,
        diagnostics: DiagnosticSink,
    ): HandlerSet {
        val map = node as? MapNode
        if (map == null) {
            diagnostics.report(
                Diagnostic(DiagnosticCode.ACTION_SYNTAX, "an on: block is a map of event to its actions", node.pos),
            )
            return HandlerSet(emptyList())
        }
        val handlers = ArrayList<Handler>()
        map.entries.forEach { (_, entry) ->
            val value = entry.value
            // `finish: ~` deletes an inherited handler; there is nothing to compile, and nothing to run.
            if (value is ScalarNode && value.type == ScalarType.NULL) return@forEach
            val line = Line(entry.key.value, entry.key.pos)
            val header = CallParser(registry, diagnostics, knows(commonScope())).event(line) ?: return@forEach
            handlers += Handler(header.second, parser(header.first, diagnostics).actions(value))
        }
        return HandlerSet(handlers)
    }

    /** An action list outside an `on:` block, with the common scope only. */
    public fun actions(
        node: RawNode?,
        diagnostics: DiagnosticSink,
    ): List<CompiledAction> = parser(null, diagnostics).actions(node)

    private fun parser(
        event: EventDef?,
        diagnostics: DiagnosticSink,
    ): ActionParser {
        val merged = scopeOf(event)
        return ActionParser(
            CallParser(registry, diagnostics, knows(merged)),
            values,
        ) { node -> condition(compilerOf(event), event, node, diagnostics) }
    }

    private fun commonScope(): ExprScope = scopeOf(null)

    private fun scopeOf(event: EventDef?): ExprScope =
        scopes.getOrPut(event?.name ?: "") {
            if (event == null) {
                scope
            } else {
                scope.copy().also { merged ->
                    event.provides.forEach { (name, type) -> if (!merged.declares(name)) merged.variable(name, type) }
                }
            }
        }

    private fun compilerOf(event: EventDef?): ExpressionCompiler =
        expressions.getOrPut(event?.name ?: "") {
            ExpressionCompiler(scopeOf(event), clock, durations, warn)
        }

    // A name a substitution may read: a variable, or the object variable of a dotted `{drop.tier}`.
    private fun knows(scope: ExprScope): (String) -> Boolean =
        { name ->
            scope.declares(name) || scope.declares(name.substringBefore('.'))
        }

    // A name that the event does not declare is a missing variable of the action, not a broken expression (R-ACT-06).
    private fun condition(
        compiler: ExpressionCompiler,
        event: EventDef?,
        node: RawNode,
        diagnostics: DiagnosticSink,
    ): CompiledExpr<Boolean>? {
        val probe = DiagnosticSink()
        val compiled = compiler.condition(node, probe)
        probe.diagnostics.forEach { found ->
            diagnostics.report(if (found.code == DiagnosticCode.EXPR_UNKNOWN_NAME) unavailable(event, found) else found)
        }
        return compiled
    }

    private fun unavailable(
        event: EventDef?,
        found: Diagnostic,
    ): Diagnostic {
        val provided =
            when {
                event == null -> "the scope declares no such variable"
                event.provides.isEmpty() -> "the event \"${event.name}\" provides no variables"
                else -> "the event \"${event.name}\" provides ${event.provides.keys.sorted().joinToString()}"
            }
        return Diagnostic(
            DiagnosticCode.ACTION_VARIABLE,
            found.message,
            found.pos,
            listOfNotNull(found.hint, provided).joinToString(" "),
        )
    }
}
