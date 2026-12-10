package dev.roxandi.quill.expr

import dev.roxandi.quill.core.RandomSource

/**
 * The data of one evaluation (R-EXP-05). Every call of a compiled expression takes its own context, so one expression
 * serves many threads; the engine keeps nothing between calls.
 */
public interface ExprContext {
    /** The source for `random()` (R-EXP-07); the expression never draws from anywhere else. */
    public val random: RandomSource

    /**
     * The value of a registered variable, of an object field named `object.field`, or of a function call: [name] is
     * the registered name and [args] are the evaluated arguments (numbers as `Double`, texts as `String`).
     *
     * A missing value is null; an implementation only reads and returns quickly. A value of a class that the
     * consumer declared is passed through as is.
     */
    public fun value(
        name: String,
        args: List<Any>,
    ): Any?
}
