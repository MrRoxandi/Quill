package dev.roxandi.quill.core.value

// A number as a config may write it: a decimal part and an exponent, both optional.
private val NUMBER = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")

// A whole number: digits with an optional minus, nothing else.
private val WHOLE = Regex("""-?\d+""")

private const val ZERO_NUMBER = 0.0

/** Reads a finite decimal number, or null when [text] is not one. */
internal fun readNumber(text: String): Double? = text.takeIf(NUMBER::matches)?.toDouble()?.takeIf(Double::isFinite)

/** Reads a finite number that is not negative, or null when [text] is not one. */
internal fun readNonNegative(text: String): Double? = readNumber(text)?.takeIf { it >= ZERO_NUMBER }

/** The text of [value] that [readNumber] turns back into it. */
internal fun formatNumber(value: Double): String = value.toString().removeSuffix(".0")

/** Reads a whole number such as `3`. */
internal class IntegerType :
    ScalarValueType<Int>(
        name = "integer",
        schema = ValueSchema("integer", "A whole number such as 3."),
        expected = "a whole number",
        example = "3",
    ) {
    override fun read(text: String): Int? = WHOLE.matchEntire(text)?.value?.toIntOrNull()

    override fun write(value: Int): String = value.toString()
}

/** Reads a decimal number such as `0.5`. */
internal class DecimalType :
    ScalarValueType<Double>(
        name = "decimal",
        schema = ValueSchema("number", "A decimal number such as 0.5."),
        expected = "a number",
        example = "0.5",
    ) {
    override fun read(text: String): Double? = readNumber(text)

    override fun write(value: Double): String = formatNumber(value)
}

/** Reads text such as `"x"`; every scalar is its text, so `on`, `yes` and `12` are strings (R-CFG-01). */
internal class TextType :
    ScalarValueType<String>(
        name = "string",
        schema = ValueSchema("string", "Text such as \"x\"."),
        expected = "text",
        example = "\"x\"",
    ) {
    override fun read(text: String): String? = text

    override fun write(value: String): String = value
}

/** Reads a boolean such as `true`; `on` and `yes` are strings, not booleans (R-CFG-01). */
internal class BooleanType :
    ScalarValueType<Boolean>(
        name = "boolean",
        schema = ValueSchema("boolean", "A boolean such as true."),
        expected = "true or false",
        example = "true",
    ) {
    override fun read(text: String): Boolean? =
        when (text.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }

    override fun write(value: Boolean): String = value.toString()
}
