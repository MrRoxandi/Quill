@file:Suppress("TooManyFunctions")

package dev.roxandi.quill.expr

import kotlin.reflect.KClass

/** The type of a value in an expression. [ANY] is a value of a consumer class, known only at evaluation time. */
internal enum class ExprType { NUMBER, BOOL, TEXT, TAG, ANY }

internal class VariableInfo(
    val name: String,
    val type: ExprType,
    val fields: Map<String, ExprType>,
)

internal class FunctionInfo(
    val name: String,
    val args: List<ExprType>,
    val returns: ExprType,
    // The value of a call that the library computes itself, such as `curve`; null asks the ExprContext.
    val body: ((List<Any>) -> Any)? = null,
)

// The names that the expression language itself uses; a consumer cannot take them.
private val BUILT_IN = setOf("tag", "random")

/**
 * The vocabulary of expressions that a consumer registers (R-EXP-02): typed variables, object variables with declared
 * fields, and functions with argument and result types. Expressions reach nothing else.
 *
 * ```kotlin
 * scope.variable("online", Int::class)
 * scope.objectVariable("drop", "tier" to String::class, "chance" to Double::class)
 * scope.function("players_near", listOf(Location::class, Double::class), Int::class)
 * scope.allow("players_near", 1, "name")   // an argument from a fixed set, R-EXP-04
 * ```
 *
 * Registration is done once, before compilation; a repeated name is an error at registration, not a diagnostic.
 */
public class ExprScope {
    private val variables = LinkedHashMap<String, VariableInfo>()
    internal val functions = LinkedHashMap<String, FunctionInfo>()
    internal val allowed = HashMap<Pair<String, Int>, Set<String>>()
    internal val openNames = HashMap<Pair<String, Int>, Boolean>()

    /** Declares [name] as a variable of [type]; its value comes from [ExprContext] at evaluation. */
    public fun variable(
        name: String,
        type: KClass<*>,
    ) {
        freeName(name)
        variables[name] = VariableInfo(name, typeOf(type), emptyMap())
    }

    /**
     * Declares [name] as a variable whose [fields] are reachable as `name.field` (R-EXP-02). Each field is a name and
     * its type, such as `"tier" to String::class`.
     */
    public fun objectVariable(
        name: String,
        vararg fields: Pair<String, KClass<*>>,
    ) {
        freeName(name)
        val types = LinkedHashMap<String, ExprType>()
        fields.forEach { (field, type) ->
            requireName(field, "field")
            require(types.put(field, typeOf(type)) == null) { "field $name.$field is declared twice" }
        }
        variables[name] = VariableInfo(name, ExprType.ANY, types)
    }

    /** Declares a function of [args] that returns [returns]. Its result type is checked when expressions compile. */
    public fun function(
        name: String,
        args: List<KClass<*>> = emptyList(),
        returns: KClass<*>,
    ) {
        freeName(name)
        functions[name] = FunctionInfo(name, args.map(::typeOf), typeOf(returns))
    }

    /**
     * Restricts argument [index] of [function] to [values] (R-EXP-04): another name is `QL-EXP-002`. The argument is
     * then written bare or quoted, such as `need(hunger)`.
     */
    public fun allow(
        function: String,
        index: Int,
        vararg values: String,
    ) {
        val declared = requireNotNull(functions[function]) { "$function is not declared" }
        require(index in declared.args.indices) { "$function has no argument $index" }
        require(values.isNotEmpty()) { "the allowed values of $function argument $index are empty" }
        values.forEach { requireName(it, "allowed value") }
        allowed[function to index] = allowed[function to index].orEmpty() + values
    }

    /**
     * Accepts a bare name for argument [index] of [function], such as `var(alertness)` or `has_tag(resting)`, where the
     * vocabulary is open and the consumer reads the name itself. The name is passed to the context as text; a tag is
     * passed without its `#`.
     */
    public fun nameArgument(
        function: String,
        index: Int,
        keepTag: Boolean = false,
    ) {
        val declared = requireNotNull(functions[function]) { "$function is not declared" }
        require(index in declared.args.indices) { "$function has no argument $index" }
        openNames[function to index] = keepTag
    }

    /** Whether [name] is a declared variable or object variable, which is what an action substitution may read. */
    public fun declares(name: String): Boolean = name in variables

    /**
     * A copy with every declared variable, object field, function and allowed value, so that a consumer can add the
     * vocabulary of one action event on top of the common scope (R-ACT-06) without changing this one.
     */
    public fun copy(): ExprScope =
        ExprScope().also { copy ->
            copy.variables.putAll(variables)
            copy.functions.putAll(functions)
            copy.allowed.putAll(allowed)
            copy.openNames.putAll(openNames)
        }

    internal fun variable(name: String): VariableInfo? = variables[name]

    internal fun function(name: String): FunctionInfo? = functions[name]

    internal fun allowed(
        function: String,
        index: Int,
    ): Set<String>? = allowed[function to index]

    internal fun openName(
        function: String,
        index: Int,
    ): Boolean? = openNames[function to index]

    /** Every registered name, for the hint of `QL-EXP-001`. */
    internal val names: Set<String> get() = variables.keys + functions.keys

    private fun freeName(name: String) {
        requireName(name, "name")
        require(name !in BUILT_IN) { "$name is part of the expression language" }
        require(name !in variables && name !in functions) { "$name is registered twice" }
    }

    private fun requireName(
        name: String,
        kind: String,
    ) {
        require(IDENTIFIER.matches(name)) { "$name is not a valid $kind" }
        require(name !in RESERVED) { "$name is a keyword" }
    }

    private companion object {
        val IDENTIFIER = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
    }
}

/** How a registered Kotlin type is checked in an expression. */
internal fun typeOf(type: KClass<*>): ExprType =
    when {
        type == Boolean::class -> ExprType.BOOL
        type == String::class || type == CharSequence::class -> ExprType.TEXT
        Number::class.java.isAssignableFrom(type.javaObjectType) -> ExprType.NUMBER
        else -> ExprType.ANY
    }

/** The base unit in which a duration in an expression is counted (R-EXP-01), chosen by the consumer. */
public enum class DurationUnit { TICKS, MILLIS }
