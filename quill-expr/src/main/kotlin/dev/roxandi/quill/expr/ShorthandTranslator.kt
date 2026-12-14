package dev.roxandi.quill.expr

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.closestMatch

// Together they bound the work and the stack of one evaluation.
private const val MAX_DEPTH = 32
private const val MAX_OPERATIONS = 512

// A shorter unknown name followed by `=` is taken for an assignment, not for a typo.
private const val MIN_TYPO = 3

// The charset of a tag name, as in quill-core's QTag.
private val TAG_NAME = Regex("[a-z0-9_./:-]+")

private val COMPARISONS =
    mapOf(
        "=" to "==",
        "==" to "==",
        "eq" to "==",
        "!=" to "!=",
        "ne" to "!=",
        "<" to "<",
        "lt" to "<",
        "<=" to "<=",
        "le" to "<=",
        ">" to ">",
        "gt" to ">",
        ">=" to ">=",
        "ge" to ">=",
        "=~" to "=~",
        "!~" to "!~",
        "in" to "in",
        "between" to "between",
    )
private val NUMERIC = setOf(ExprType.NUMBER, ExprType.ANY)
private val LOGICAL = setOf(ExprType.BOOL, ExprType.ANY)

/** One value that an expression reads at evaluation: a variable, a field of an object variable or a function call. */
internal sealed interface Access {
    /** What the value must be. */
    val type: ExprType

    /** The name the context knows it by, such as `online`, `drop.tier` or `players_near`. */
    val key: String

    data class Variable(
        override val key: String,
        override val type: ExprType,
    ) : Access

    data class Field(
        val objectName: String,
        val field: String,
        override val type: ExprType,
    ) : Access {
        override val key: String = "$objectName.$field"
    }

    data class Call(
        override val key: String,
        override val type: ExprType,
        val body: ((List<Any>) -> Any)? = null,
    ) : Access
}

/**
 * A parsed piece of the source: [text] is the JEXL of R-EXP-01, [code] is what is really evaluated, with every value
 * going through the view of the sandbox.
 */
internal data class Term(
    val type: ExprType,
    val text: String,
    val code: String = text,
) {
    fun number(): String {
        if (type !in NUMERIC) wrong("expected a number, got ${shorten(text)}")
        return if (type == ExprType.ANY) "_.num($code)" else code
    }

    fun flag(): String {
        if (type !in LOGICAL) wrong("expected true or false, got ${shorten(text)}")
        return if (type == ExprType.ANY) "_.bool($code)" else code
    }
}

/** The JEXL of one source, the code to evaluate it and what that code reads through the sandbox view. */
internal class Translation(
    val text: String,
    val code: String,
    val accesses: List<Access>,
)

/**
 * The short syntax of R-EXP-01 translated into JEXL, with the names and types checked against [ExprScope] (R-EXP-04).
 *
 * This grammar is the first line of the sandbox: JEXL only ever sees text built here, out of operators, literals and
 * registered names. A consumer usually compiles through [ExpressionCompiler]; this class is for showing the JEXL.
 */
public class ShorthandTranslator(
    private val scope: ExprScope,
    private val durations: DurationUnit = DurationUnit.TICKS,
) {
    /** The JEXL of the condition [source], or null with a diagnostic in [diagnostics]. */
    public fun condition(
        source: String,
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): String? = checked(source, ExprType.BOOL, at, diagnostics)

    /** The JEXL of the arithmetic formula [source], or null with a diagnostic in [diagnostics]. */
    public fun formula(
        source: String,
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): String? = checked(source, ExprType.NUMBER, at, diagnostics)

    internal fun translate(
        source: String,
        expected: ExprType,
    ): Translation {
        val accesses = ArrayList<Access>()
        val term = parse(source, expected, accesses)
        val code = if (expected == ExprType.BOOL) term.flag() else term.number()
        return Translation(term.text, code, accesses)
    }

    /** Parses one source into the plan shared with the other parts of a condition group (R-EXP-08). */
    internal fun parse(
        source: String,
        expected: ExprType,
        accesses: MutableList<Access>,
    ): Term = Parser(scope, durations, tokenize(source), accesses).whole(expected)

    private fun checked(
        source: String,
        expected: ExprType,
        at: SourcePos,
        diagnostics: DiagnosticSink,
    ): String? =
        try {
            translate(source, expected).text
        } catch (e: ExprException) {
            report(e, source, at, diagnostics)
        }
}

/** Reports a stopped translation as the diagnostic of its code, with the position and the short source. */
internal fun report(
    e: ExprException,
    source: String,
    at: SourcePos,
    diagnostics: DiagnosticSink,
): Nothing? {
    diagnostics.report(Diagnostic(e.code, "${e.message} in \"${shorten(source)}\"", at, e.hint))
    return null
}

// One function per rule of the grammar. The precedence is that of JEXL, so the parts are simply joined.
@Suppress("TooManyFunctions")
private class Parser(
    private val scope: ExprScope,
    private val durations: DurationUnit,
    private val tokens: List<Token>,
    private val accesses: MutableList<Access>,
) {
    private var at = 0
    private var depth = 0
    private var operations = 0

    private val next get() = tokens[at]

    // A quoted "and" is a text, not an operator.
    private val operator get() =
        next.text.takeIf { next.kind == TokenKind.OPERATOR || next.kind == TokenKind.WORD }

    fun whole(expected: ExprType): Term {
        val term = expression()
        if (next.kind != TokenKind.END) unexpected()
        val fits =
            when (expected) {
                ExprType.BOOL -> term.type in LOGICAL
                ExprType.NUMBER -> term.type in NUMERIC
                else -> true
            }
        if (!fits) {
            throw ExprException(
                DiagnosticCode.EXPR_RESULT_TYPE,
                "expected ${describe(expected)}, got ${shorten(term.text)}",
            )
        }
        return term
    }

    private fun expression(): Term {
        val condition = or()
        if (!accept("?")) return condition
        return nested {
            operation()
            val yes = expression()
            expect(":")
            val no = expression()
            if (yes.type != no.type) wrong("both sides of ?: must be of one type")
            val text = "${condition.text} ? ${yes.text} : ${no.text}"
            Term(yes.type, text, "${condition.flag()} ? ${yes.code} : ${no.code}")
        }
    }

    private fun or() = logical("||", setOf("|", "||", "or"), ::and)

    private fun and() = logical("&&", setOf("&", "&&", "and"), ::comparison)

    private fun logical(
        jexl: String,
        spellings: Set<String>,
        operand: () -> Term,
    ): Term {
        var left = operand()
        while (operator in spellings) {
            skipOperator()
            val right = operand()
            val code = "${left.flag()} $jexl ${right.flag()}"
            left = Term(ExprType.BOOL, "${left.text} $jexl ${right.text}", code)
        }
        return left
    }

    private fun comparison(): Term {
        val left = additive()
        val jexl = COMPARISONS[operator] ?: return left
        skipOperator()
        val result =
            when (jexl) {
                "in" -> {
                    if (next.text == "[") member(left, "=~") else between(left, spelled = false)
                }

                "between" -> {
                    between(left, spelled = true)
                }

                "=~", "!~" -> {
                    // Anything but a list would be a regular expression, which can hang the server.
                    if (next.text != "[") forbidden("a regular expression")
                    member(left, jexl)
                }

                "==", "!=" -> {
                    equality(left, jexl)
                }

                else -> {
                    val number = left.number()
                    val right = additive()
                    val code = "$number $jexl ${right.number()}"
                    Term(ExprType.BOOL, "${left.text} $jexl ${right.text}", code)
                }
            }
        if (operator in COMPARISONS) wrong("comparisons cannot be chained, join them with &")
        return result
    }

    private fun equality(
        left: Term,
        jexl: String,
    ): Term {
        val right = if (isBareValue(left.type)) quoted(take().text) else additive()
        val sameType = left.type == right.type && left.type != ExprType.TAG
        if (!sameType && left.type != ExprType.ANY && right.type != ExprType.ANY) {
            wrong("cannot compare ${shorten(left.text)} with ${shorten(right.text)}")
        }
        val text = "${left.text} $jexl ${right.text}"
        return Term(ExprType.BOOL, text, "${left.code} $jexl ${right.code}")
    }

    // `phase=announced`: a bare word to the right of a text is that text, unless it names something registered.
    private fun isBareValue(left: ExprType): Boolean {
        val bare =
            next.kind == TokenKind.WORD && next.text !in RESERVED &&
                tokens[at + 1].text != "(" && tokens[at + 1].text != "."
        val known = scope.variable(next.text) != null || scope.function(next.text) != null
        return bare &&
            when (left) {
                ExprType.TEXT, ExprType.ANY -> !known
                else -> false
            }
    }

    // `x in 0.2..0.5` or `x between 0.2 and 0.5`. The code evaluates x once, so `random()` is drawn once.
    private fun between(
        left: Term,
        spelled: Boolean,
    ): Term {
        // Checked first: `phase in rest` is a missing list, not an unknown word.
        val value = left.number()
        val from = additive()
        if (spelled) {
            if (operator != "and") wrong("write `between a and b`")
            skipOperator()
        } else {
            expect("..")
        }
        val to = additive()
        val text = "(${left.text} >= ${from.text} && ${left.text} <= ${to.text})"
        return Term(ExprType.BOOL, text, "_.between($value, ${from.number()}, ${to.number()})")
    }

    private fun member(
        left: Term,
        jexl: String,
    ): Term {
        val items = list()
        val types = items.map { it.type }.toSet()
        val fits =
            when (left.type) {
                ExprType.TEXT, ExprType.NUMBER -> types.all { it == left.type }
                ExprType.ANY -> types.size <= 1
                else -> false
            }
        if (!fits) wrong("the list does not match ${shorten(left.text)}")
        val text = "${left.text} $jexl [${items.joinToString { it.text }}]"
        return Term(ExprType.BOOL, text, "${left.code} $jexl [${items.joinToString { it.code }}]")
    }

    private fun list(): List<Term> {
        expect("[")
        val items = ArrayList<Term>()
        while (!accept("]")) {
            if (items.isNotEmpty()) expect(",")
            items +=
                when {
                    next.kind == TokenKind.NUMBER -> number(take().text)
                    isName() && next.text !in RESERVED -> quoted(take().text)
                    else -> wrong("a list holds names or numbers, got ${shorten(next.text)}")
                }
        }
        return items
    }

    private fun additive() = arithmetic(setOf("+", "-"), ::multiplicative)

    private fun multiplicative() = arithmetic(setOf("*", "/", "%"), ::unary)

    private fun arithmetic(
        operators: Set<String>,
        operand: () -> Term,
    ): Term {
        var left = operand()
        while (operator in operators) {
            val jexl = next.text
            skipOperator()
            val right = operand()
            val code = "${left.number()} $jexl ${right.number()}"
            left = Term(ExprType.NUMBER, "${left.text} $jexl ${right.text}", code)
        }
        return left
    }

    private fun unary(): Term =
        when (operator) {
            "!", "not" -> {
                skipOperator()
                nested {
                    val term = unary()
                    Term(ExprType.BOOL, "!${term.text}", "!${term.flag()}")
                }
            }

            "-" -> {
                skipOperator()
                nested {
                    val term = unary()
                    // Two minuses side by side would be a decrement.
                    val text = if (term.text.startsWith('-')) "-(${term.text})" else "-${term.text}"
                    Term(ExprType.NUMBER, text, "-(${term.number()})")
                }
            }

            else -> {
                primary()
            }
        }

    private fun primary(): Term =
        when (next.kind) {
            TokenKind.NUMBER -> {
                number(take().text)
            }

            TokenKind.STRING -> {
                quoted(take().text)
            }

            TokenKind.TAG -> {
                tag(take().text)
            }

            TokenKind.WORD -> {
                word()
            }

            else -> {
                if (!accept("(")) unexpected()
                nested {
                    val inner = expression()
                    expect(")")
                    Term(inner.type, "(${inner.text})", "(${inner.code})")
                }
            }
        }

    private fun number(source: String): Term {
        readNumber(source)?.let { return Term(ExprType.NUMBER, source, "${it}d") }
        // A duration is its number of ticks or milliseconds (R-EXP-01).
        val value = readDuration(source, durations) ?: wrong("not a number or a duration: $source")
        return Term(ExprType.NUMBER, value.toString(), "${value.toDouble()}d")
    }

    // A quote in the text must not close the JEXL literal: that would be an injection of the expression.
    private fun quoted(value: String): Term {
        val escaped = value.replace("\\", "\\\\").replace("'", "\\'")
        return Term(ExprType.TEXT, "'$escaped'")
    }

    private fun tag(name: String) = Term(ExprType.TAG, "tag(${quoted(name).text})", quoted("#$name").text)

    private fun word(): Term {
        val name = take().text
        operation()
        val variable = scope.variable(name)
        return when {
            name == "true" || name == "false" -> {
                Term(ExprType.BOOL, name)
            }

            variable != null -> {
                if (next.text == "(") badArgument("$name is not a function")
                variable(variable)
            }

            else -> {
                // A member or a call of something unknown is a way to a class, not a missing name.
                if (next.text == "." || next.text == "[") forbidden("a member of $name")
                if (next.text == "(" && ':' in name) forbidden("$name(")
                call(name)
            }
        }
    }

    private fun variable(variable: VariableInfo): Term {
        if (next.kind == TokenKind.OPERATOR && next.text == ".") {
            return field(variable)
        }
        val index = accesses.size
        accesses += Access.Variable(variable.name, variable.type)
        return Term(variable.type, variable.name, "_.at($index)")
    }

    private fun field(variable: VariableInfo): Term {
        skipOperator()
        if (next.kind != TokenKind.WORD || next.text in RESERVED) forbidden("a field of ${variable.name}")
        val field = take().text
        // A method of a value is a way out of the sandbox, whatever the value is.
        if (next.text == "(") forbidden(".$field(")
        if (variable.fields.isEmpty()) forbidden(".$field")
        val type = variable.fields[field] ?: unknownField(variable, field)
        val index = accesses.size
        accesses += Access.Field(variable.name, field, type)
        return Term(type, "${variable.name}.$field", "_.at($index)")
    }

    private fun call(name: String): Term =
        when (name) {
            "random" -> {
                if (next.text == "(") {
                    nested { expect("(") }
                    if (!accept(")")) wrongArity(name, 0)
                }
                Term(ExprType.NUMBER, "random()", "_.random()")
            }

            "tag" -> {
                tagCall()
            }

            else -> {
                declaredCall(name)
            }
        }

    private fun tagCall(): Term {
        if (next.text != "(") wrong("tag takes a name")
        nested { expect("(") }
        if (!isName() || next.text in RESERVED) wrongArity("tag", 1)
        val name = take().text
        if (!TAG_NAME.matches(name)) badArgument("tag takes a tag name such as winter or manna:open")
        if (!accept(")")) wrongArity("tag", 1)
        return tag(name)
    }

    private fun declaredCall(name: String): Term {
        val function = scope.function(name) ?: unknownWord(name)
        if (next.text != "(") {
            unknownWord(name, "$name is a function, write $name(${function.args.size} argument(s))")
        }
        val args = arguments(function)
        if (args.size != function.args.size) wrongArity(name, function.args.size)
        val index = accesses.size
        accesses += Access.Call(name, function.returns, function.body)
        val code = (listOf(index.toString()) + args.map { it.code }).joinToString(", ")
        return Term(function.returns, "$name(${args.joinToString { it.text }})", "_.call($code)")
    }

    private fun unknownWord(
        name: String,
        hint: String? = null,
    ): Nothing {
        val similar = closestMatch(name, scope.names)
        if (next.text == "=" && (similar == null || name.length < MIN_TYPO)) forbidden("assignment to $name")
        throw ExprException(
            DiagnosticCode.EXPR_UNKNOWN_NAME,
            "unknown variable or function ${shorten(name)}",
            hint ?: hintOf(similar),
        )
    }

    private fun unknownField(
        variable: VariableInfo,
        field: String,
    ): Nothing {
        val hint = closestMatch(field, variable.fields.keys)?.let { "did you mean \"${variable.name}.$it\"?" }
        throw ExprException(
            DiagnosticCode.EXPR_UNKNOWN_NAME,
            "unknown field ${variable.name}.${shorten(field)}",
            hint,
        )
    }

    private fun arguments(function: FunctionInfo): List<Term> =
        nested {
            expect("(")
            val args = ArrayList<Term>()
            while (!accept(")")) {
                if (args.isNotEmpty()) expect(",")
                val type = function.args.getOrNull(args.size) ?: wrongArity(function.name, function.args.size)
                args += argument(function, type, args.size)
            }
            args
        }

    @Suppress("CyclomaticComplexMethod")
    private fun argument(
        function: FunctionInfo,
        type: ExprType,
        index: Int,
    ): Term {
        val allowed = scope.allowed(function.name, index)
        val open = scope.openName(function.name, index)
        if (allowed == null && open == null) {
            val term = expression()
            return when (type) {
                ExprType.NUMBER -> {
                    Term(ExprType.NUMBER, term.text, term.number())
                }

                ExprType.BOOL -> {
                    Term(ExprType.BOOL, term.text, term.flag())
                }

                ExprType.TEXT -> {
                    when (term.type) {
                        ExprType.TEXT -> term
                        ExprType.ANY -> Term(ExprType.TEXT, term.text, "_.text(${term.code})")
                        else -> badArgument("${function.name} takes a text as argument ${index + 1}")
                    }
                }

                else -> {
                    term
                }
            }
        }
        return if (allowed != null) name(function.name, allowed) else openName(function.name, open == true)
    }

    private fun name(
        function: String,
        allowed: Set<String>,
    ): Term {
        // A quoted name may be a keyword: `curve('in', x)` for a curve named `in`.
        if (!isName() || (next.kind == TokenKind.WORD && next.text in RESERVED)) badArgument("$function takes a name")
        val name = take().text
        if (name !in allowed) {
            val hint = closestMatch(name, allowed)?.let { "did you mean \"$it\"?" }
            throw ExprException(
                DiagnosticCode.EXPR_ARGUMENT_NOT_ALLOWED,
                "there is no ${shorten(name)} for $function",
                hint,
            )
        }
        return quoted(name)
    }

    private fun openName(
        function: String,
        keepTag: Boolean,
    ): Term {
        if (!isName() && next.kind != TokenKind.TAG) badArgument("$function takes a name")
        val token = take()
        return when (token.kind) {
            TokenKind.WORD -> {
                if (token.text in RESERVED) badArgument("$function takes a name") else quoted(token.text)
            }

            TokenKind.STRING -> {
                quoted(token.text)
            }

            TokenKind.TAG -> {
                quoted((if (keepTag) "#" else "") + token.text)
            }

            else -> {
                badArgument("$function takes a name")
            }
        }
    }

    private fun isName() = next.kind == TokenKind.WORD || next.kind == TokenKind.STRING

    private fun wrongArity(
        function: String,
        expected: Int,
    ): Nothing = badArgument("$function takes $expected argument(s)")

    private fun badArgument(
        message: String,
        hint: String? = null,
    ): Nothing = throw ExprException(DiagnosticCode.EXPR_ARGUMENT_TYPE, message, hint)

    private fun <T> nested(read: () -> T): T {
        if (++depth > MAX_DEPTH) forbidden("nesting deeper than $MAX_DEPTH")
        return read().also { depth-- }
    }

    private fun operation() {
        if (++operations > MAX_OPERATIONS) forbidden("more than $MAX_OPERATIONS operators and words")
    }

    private fun skipOperator() {
        operation()
        at++
    }

    private fun take(): Token = tokens[at++]

    private fun accept(symbol: String): Boolean {
        val found = next.kind == TokenKind.OPERATOR && next.text == symbol
        if (found) at++
        return found
    }

    private fun expect(symbol: String) {
        if (!accept(symbol)) wrong("expected $symbol, got ${shorten(next.text)}")
    }

    private fun unexpected(): Nothing {
        when (next.text) {
            // `x[0]` reads from an object, `.` calls a method of one.
            "[", "." -> forbidden(next.text)
        }
        wrong("unexpected ${shorten(next.text)}")
    }

    private fun describe(type: ExprType) = if (type == ExprType.BOOL) "true or false" else "a number"

    private fun hintOf(similar: String?) = similar?.let { "did you mean \"$it\"?" }
}
