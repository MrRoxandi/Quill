package dev.roxandi.quill.expr

import dev.roxandi.quill.core.value.Curve

private const val CURVE = "curve"

/**
 * Declares `curve(name, x)` (R-EXP-09): the value of the curve [curves] has under `name` at the number `x`. The name
 * is one of the keys of [curves], so another one is `QL-EXP-002` at compile time; the library computes the value
 * itself, the [ExprContext] is not asked. With no curves every name is `QL-EXP-002`; a name that is a keyword of the
 * language is written quoted, such as `curve('in', x)`.
 *
 * @throws IllegalArgumentException when `curve` is already registered in this scope.
 */
public fun ExprScope.curves(curves: Map<String, Curve>) {
    // Checks that the name is free, as any function of the consumer.
    function(CURVE, listOf(String::class, Double::class), Double::class)
    val known = curves.toMap()
    functions[CURVE] =
        FunctionInfo(CURVE, listOf(ExprType.TEXT, ExprType.NUMBER), ExprType.NUMBER) { args ->
            known.getValue(args[0] as String).at(args[1] as Double)
        }
    // Not allow(): a curve name may be a keyword of the language, written quoted, and the set may be empty.
    allowed[CURVE to 0] = known.keys
}
