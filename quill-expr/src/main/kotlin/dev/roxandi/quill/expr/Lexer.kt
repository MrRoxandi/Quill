package dev.roxandi.quill.expr

import dev.roxandi.quill.core.DiagnosticCode

// A limit of the config format.
private const val MAX_LENGTH = 4_000

// No nested repetition: the input comes from users.
private val SPACE = Regex("""\s+""")
private val COMMENT = Regex("""//|/\*|##|#pragma\b""")
private val TAG = Regex("""#[a-z0-9_./:-]+""")
private val NUMBER = Regex("""\d+(?:\.\d+)?(?:[eE][+-]?\d+)?[A-Za-z0-9_]*""")
private val STRING = Regex(""""[^"\\\p{Cntrl}]*"|'[^'\\\p{Cntrl}]*'""")

// No repeated group: Java matches one by recursion, and a long `a:a:a…` would overflow the stack.
private val WORD = Regex("""[A-Za-z_][A-Za-z0-9_]*(?::[a-z0-9_][a-z0-9_./:-]*)?""")

// Longest first. What is not in ALLOWED is an operator of JEXL that the sandbox does not have.
private val OPERATORS =
    (
        ">>> === !== && || == != <= >= =~ !~ =^ =$ !^ !$ << >> -> => += -= *= /= %= &= |= ^= ++ -- := ?? ?: ?. .. " +
            "= < > + - * / % ! & | ( ) [ ] , ? : . ; { } ~ ^ `"
    ).split(' ')
private val ALLOWED = "&& || == != <= >= =~ !~ .. = < > + - * / % ! & | ( ) [ ] , ? : .".split(' ').toSet()

private val FORBIDDEN_WORDS =
    "new for while do if else function return let const break continue switch case import instanceof null try throw"
        .split(' ')
        .toSet()

/** Words that cannot be registered or be a bare value. */
internal val RESERVED = FORBIDDEN_WORDS + "true false and or not eq ne lt le gt ge in".split(' ')

/** Stops the translation of one expression. */
internal class ExprException(
    val code: DiagnosticCode,
    message: String,
    val hint: String? = null,
) : RuntimeException(message)

internal fun forbidden(what: String): Nothing =
    throw ExprException(DiagnosticCode.EXPR_FORBIDDEN, "not allowed in an expression: $what")

internal fun wrong(message: String): Nothing = throw ExprException(DiagnosticCode.EXPR_SYNTAX, message)

internal enum class TokenKind { NUMBER, STRING, TAG, WORD, OPERATOR, END }

/** [text] of a string is without quotes, of a tag without `#`. */
internal data class Token(
    val kind: TokenKind,
    val text: String,
)

internal fun tokenize(source: String): List<Token> {
    if (source.length > MAX_LENGTH) forbidden("more than $MAX_LENGTH characters")
    val tokens = ArrayList<Token>()
    var at = SPACE.matchAt(source, 0)?.value?.length ?: 0
    while (at < source.length) {
        val (token, length) = tokenAt(source, at)
        tokens += token
        at += length
        at += SPACE.matchAt(source, at)?.value?.length ?: 0
    }
    tokens.forEachIndexed { index, token ->
        // `var(x)` is a word of ours, `var x` declares a variable.
        val declaration = token.text == "var" && tokens.getOrNull(index + 1)?.text != "("
        if (token.kind == TokenKind.WORD && (token.text in FORBIDDEN_WORDS || declaration)) forbidden(token.text)
    }
    return tokens + Token(TokenKind.END, "the end")
}

/**
 * Reading a number: [text] as written, without a unit. A duration is read separately, as its number of ticks or
 * milliseconds (R-EXP-01); a part of a unit is refused rather than rounded.
 *
 * shortcut: unify with quill-core value helpers when ValueRegistry lands.
 */
internal fun readNumber(text: String): Double? =
    text.takeIf(PLAIN_NUMBER::matches)?.toDouble()?.takeIf { it.isFinite() }

// A literal of JEXL: no unit suffix and no leading sign, which the unary minus of the grammar handles.
private val PLAIN_NUMBER = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")

private fun tokenAt(
    source: String,
    at: Int,
): Pair<Token, Int> {
    COMMENT.matchAt(source, at)?.let { forbidden(it.value) }

    fun read(
        kind: TokenKind,
        pattern: Regex,
        text: (String) -> String = { it },
    ) = pattern.matchAt(source, at)?.value?.let { Token(kind, text(it)) to it.length }

    return read(TokenKind.NUMBER, NUMBER)
        ?: read(TokenKind.WORD, WORD)
        ?: read(TokenKind.TAG, TAG) { it.drop(1) }
        ?: read(TokenKind.STRING, STRING) { it.substring(1, it.length - 1) }
        ?: operatorAt(source, at)
}

private fun operatorAt(
    source: String,
    at: Int,
): Pair<Token, Int> {
    val operator = OPERATORS.firstOrNull { source.startsWith(it, at) }
    return when {
        operator == "." && source.getOrNull(at + 1)?.isDigit() == true -> wrong("write a number with a leading 0")
        operator != null && operator !in ALLOWED -> forbidden(operator)
        operator != null -> Token(TokenKind.OPERATOR, operator) to operator.length
        '\\' in source -> forbidden("\\")
        else -> wrong("unexpected ${source[at]}")
    }
}
