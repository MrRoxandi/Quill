package dev.roxandi.quill.expr

import dev.roxandi.quill.core.Clock
import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.SourcePos
import org.apache.commons.jexl3.JexlBuilder
import org.apache.commons.jexl3.JexlContext
import org.apache.commons.jexl3.JexlEngine
import org.apache.commons.jexl3.JexlException
import org.apache.commons.jexl3.JexlExpression
import org.apache.commons.jexl3.JexlFeatures
import org.apache.commons.jexl3.introspection.JexlPermissions
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicLong

// A report of a failed evaluation is repeated no more often than this, one minute of the clock (R-EXP-06).
private const val WARNING_PERIOD = 60_000L

// A text of the context is only read and compared, a longer one is a mistake.
private const val MAX_TEXT = 1_024

/**
 * Compiles conditions and formulas once, at load (R-EXP-05). A wrong one gives a diagnostic and null.
 *
 * [warn] receives the failures of evaluation, at most once a minute of [clock] for each expression (R-EXP-06); the
 * failure itself never reaches the caller, a condition becomes `false` and a formula takes the fallback of the caller.
 * [durations] is the base unit of a duration in an expression (R-EXP-01).
 */
public class ExpressionCompiler(
    scope: ExprScope,
    private val clock: Clock,
    durations: DurationUnit = DurationUnit.TICKS,
    private val warn: (Diagnostic) -> Unit,
) {
    private val translator = ShorthandTranslator(scope, durations)
    private val jexl = newSandbox()

    /** A condition: it is `true` or `false`, and a failure at evaluation is `false` (R-EXP-06). */
    public fun condition(
        source: String,
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): CompiledExpr<Boolean>? = compile(source, ExprType.BOOL, at, diagnostics) { it as Boolean }

    /** A formula: it gives a finite number; on a failure at evaluation the caller's fallback is used (R-EXP-06). */
    public fun formula(
        source: String,
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): CompiledExpr<Double>? =
        compile(source, ExprType.NUMBER, at, diagnostics) {
            (it as Number).toDouble().takeIf(Double::isFinite)
        }

    /**
     * A condition as written in the config (R-EXP-08): a string, a list of conditions joined with `&&`, or a map of
     * `all:`, `any:` and `not:`. All parts become one expression, so the order and the nesting are free.
     */
    public fun condition(
        node: RawNode,
        diagnostics: DiagnosticSink,
    ): CompiledExpr<Boolean>? {
        val translation = ConditionGroups(translator).compile(node, diagnostics) ?: return null
        return build(translation, node.pos, translation.text, diagnostics) { it as Boolean }
    }

    private fun <T : Any> compile(
        source: String,
        expected: ExprType,
        at: SourcePos,
        diagnostics: DiagnosticSink,
        read: (Any?) -> T?,
    ): CompiledExpr<T>? =
        try {
            build(translator.translate(source, expected), at, source, diagnostics, read)
        } catch (e: ExprException) {
            report(e, source, at, diagnostics)
        }

    private fun <T : Any> build(
        translation: Translation,
        at: SourcePos,
        source: String,
        diagnostics: DiagnosticSink,
        read: (Any?) -> T?,
    ): CompiledExpr<T>? =
        try {
            val script = jexl.createExpression(translation.code)
            CompiledExpr(translation.text, script, translation.accesses, read, clock) { reason ->
                // A line break from a config or the host must not start a line of the log.
                val message = "$at: \"${shorten(source)}\" failed: $reason"
                val clean = message.map { if (it.isISOControl()) ' ' else it }.joinToString("")
                warn(Diagnostic(DiagnosticCode.EXPR_EVALUATION, clean, at))
            }
        } catch (e: JexlException) {
            // The translator should leave nothing that JEXL refuses.
            diagnostics.report(
                Diagnostic(DiagnosticCode.EXPR_SYNTAX, "${e.message} in \"${shorten(source)}\"", at),
            )
            null
        }
}

/** A compiled condition or formula. Safe to share between threads: each evaluation gets its own context (R-EXP-05). */
public class CompiledExpr<T : Any>
    internal constructor(
        /** The JEXL of R-EXP-01. */
        public val jexl: String,
        private val script: JexlExpression,
        private val accesses: List<Access>,
        private val read: (Any?) -> T?,
        private val clock: Clock,
        private val failed: (String) -> Unit,
    ) {
        private val nextWarning = AtomicLong(Long.MIN_VALUE)

        /** The value, or [fallback] if the evaluation fails (R-EXP-06): nothing here may stop the caller's tick. */
        @Suppress("TooGenericExceptionCaught")
        public fun evaluate(
            context: ExprContext,
            fallback: T,
        ): T =
            try {
                val view = ExprView(accesses, context)
                read(script.evaluate(SingleValue(view))) ?: fail("no usable result", fallback)
            } catch (e: Exception) {
                val cause = generateSequence<Throwable>(e) { it.cause }.last()
                fail(cause.message ?: cause.javaClass.simpleName, fallback)
            }

        private fun fail(
            reason: String,
            fallback: T,
        ): T {
            val now = clock.nowMillis
            val next = nextWarning.get()
            if (now >= next && nextWarning.compareAndSet(next, now + WARNING_PERIOD)) failed(reason)
            return fallback
        }
    }

/** A condition that fails is false (R-EXP-06). */
public fun CompiledExpr<Boolean>.test(context: ExprContext): Boolean = evaluate(context, false)

private class SingleValue(
    private val view: ExprView,
) : JexlContext {
    override fun get(name: String): Any? = view

    override fun has(name: String): Boolean = name == "_"

    override fun set(
        name: String,
        value: Any?,
    ): Unit = throw UnsupportedOperationException("expressions only read")
}

/**
 * The only object an expression can see (R-EXP-03), and the only class whose methods JEXL may call. Read only.
 * Every value of the context passes here, so that a declared number, Boolean or text is really one, and a missing
 * value is an error rather than a null that `!` would turn into true.
 */
internal class ExprView(
    private val accesses: List<Access>,
    private val context: ExprContext,
) {
    fun at(index: Int): Any = checked(accesses[index], context.value(accesses[index].key, emptyList()))

    fun call(
        index: Int,
        vararg args: Any,
    ): Any {
        val access = accesses[index]
        val body = (access as? Access.Call)?.body
        return checked(access, if (body != null) body(args.toList()) else context.value(access.key, args.toList()))
    }

    fun random(): Double = context.random.nextDouble()

    fun num(value: Any): Double {
        val number = if (value is String) value.toDoubleOrNull() else (value as? Number)?.toDouble()
        return requireNotNull(number?.takeIf { it.isFinite() }) { "not a number" }
    }

    fun text(value: Any): String = requireNotNull((value as? String)?.takeIf { it.length <= MAX_TEXT }) { "not a text" }

    fun bool(value: Any): Boolean = requireNotNull(value as? Boolean) { "not true or false" }

    fun between(
        value: Double,
        from: Double,
        to: Double,
    ): Boolean = value >= from && value <= to

    private fun checked(
        access: Access,
        value: Any?,
    ): Any {
        val clean =
            when (access.type) {
                ExprType.NUMBER -> (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
                ExprType.BOOL -> value as? Boolean
                ExprType.TEXT -> (value as? String)?.takeIf { it.length <= MAX_TEXT }
                else -> value
            }
        return clean ?: throw IllegalStateException("no ${access.type.name.lowercase()} value of ${access.key}")
    }
}

/** The second line of the sandbox (R-EXP-03): no statements of any kind, and no class but [ExprView]. */
internal fun newSandbox(): JexlEngine =
    JexlBuilder()
        .features(JexlFeatures.createNone().methodCall(true).structuredLiteral(true))
        .permissions(OnlyExprView)
        .strict(true)
        .silent(false)
        .safe(false)
        .antish(false)
        .cache(0)
        .create()

// Not JexlPermissions.ClassPermissions: that also allows what an allowed class inherits, `getClass()` among it.
internal object OnlyExprView : JexlPermissions {
    private val view = ExprView::class.java

    override fun allow(pack: Package): Boolean = false

    override fun allow(clazz: Class<*>): Boolean = clazz == view

    override fun allow(ctor: Constructor<*>): Boolean = false

    override fun allow(field: Field): Boolean = false

    override fun allow(method: Method): Boolean = method.declaringClass == view

    override fun allow(
        clazz: Class<*>,
        method: Method,
    ): Boolean = allow(clazz) && allow(method)

    override fun compose(vararg src: String): JexlPermissions = this
}
