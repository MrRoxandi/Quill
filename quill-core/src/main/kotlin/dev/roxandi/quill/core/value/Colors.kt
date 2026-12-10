package dev.roxandi.quill.core.value

// The sixteen named colors of MiniMessage, as the RGB part of `#rrggbb`; a name is always opaque.
private const val BLACK = 0x000000
private const val DARK_BLUE = 0x0000AA
private const val DARK_GREEN = 0x00AA00
private const val DARK_AQUA = 0x00AAAA
private const val DARK_RED = 0xAA0000
private const val DARK_PURPLE = 0xAA00AA
private const val GOLD = 0xFFAA00
private const val GRAY = 0xAAAAAA
private const val DARK_GRAY = 0x555555
private const val BLUE = 0x5555FF
private const val GREEN = 0x55FF55
private const val AQUA = 0x55FFFF
private const val RED = 0xFF5555
private const val LIGHT_PURPLE = 0xFF55FF
private const val YELLOW = 0xFFFF55
private const val WHITE = 0xFFFFFF

private const val ALPHA_MASK: Long = 0xFF000000
private const val OPAQUE_ALPHA = 0xFF
private const val ALPHA_SHIFT = 24
private const val RGB_MASK = 0xFFFFFF
private const val HEX_DIGITS = 6
private const val HEX_DIGITS_WITH_ALPHA = 8
private const val HEX_RADIX = 16

private val HEX = Regex("[0-9a-fA-F]{6}|[0-9a-fA-F]{8}")

private val NAMED: Map<String, QColor> =
    mapOf(
        "black" to BLACK,
        "dark_blue" to DARK_BLUE,
        "dark_green" to DARK_GREEN,
        "dark_aqua" to DARK_AQUA,
        "dark_red" to DARK_RED,
        "dark_purple" to DARK_PURPLE,
        "gold" to GOLD,
        "gray" to GRAY,
        "dark_gray" to DARK_GRAY,
        "blue" to BLUE,
        "green" to GREEN,
        "aqua" to AQUA,
        "red" to RED,
        "light_purple" to LIGHT_PURPLE,
        "yellow" to YELLOW,
        "white" to WHITE,
    ).mapValues { QColor(it.value or ALPHA_MASK.toInt()) }

/** A color as packed ARGB, such as `#ff9f1a` or `#80ff9f1a` (docs/SPEC.md §4). */
@JvmInline public value class QColor(
    public val argb: Int,
) {
    /** The written form: `#rrggbb`, or `#aarrggbb` when the color is not opaque. */
    public fun format(): String =
        if (argb ushr ALPHA_SHIFT == OPAQUE_ALPHA) {
            "#" + Integer.toHexString(argb and RGB_MASK).padStart(HEX_DIGITS, '0')
        } else {
            "#" + Integer.toHexString(argb).padStart(HEX_DIGITS_WITH_ALPHA, '0')
        }
}

/** Reads a color as hex with an optional alpha, `#ff9f1a` or `#80ff9f1a`, or as a name such as `gold`. */
internal class ColorType :
    ScalarValueType<QColor>(
        name = "color",
        schema = ValueSchema("string", "A color as #rrggbb, #aarrggbb or a name such as gold."),
        expected = "a color",
        example = "#ff9f1a",
    ) {
    override fun read(text: String): QColor? {
        val named = NAMED[text]
        val digits = text.removePrefix("#")
        return when {
            named != null -> named
            digits.length == text.length || !HEX.matches(digits) -> null
            digits.length == HEX_DIGITS -> QColor(digits.toLong(HEX_RADIX).toInt() or ALPHA_MASK.toInt())
            else -> QColor(digits.toLong(HEX_RADIX).toInt())
        }
    }

    override fun write(value: QColor): String = value.format()
}
