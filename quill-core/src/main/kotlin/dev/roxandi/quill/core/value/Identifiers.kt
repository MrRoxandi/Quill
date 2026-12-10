package dev.roxandi.quill.core.value

import java.time.DayOfWeek
import java.time.LocalTime

private const val DAY_NAME_LENGTH = 3

private val NAMESPACE = Regex("[a-z0-9_.-]+")
private val PATH_PART = Regex("[a-z0-9_./-]+")
private val TAG_NAME = Regex("[a-z0-9_./:-]+")
private val TIME = Regex("""([01]\d|2[0-3]):[0-5]\d""")
private val SHORT_DAYS: Map<String, DayOfWeek> = DayOfWeek.values().associateBy { it.name.take(DAY_NAME_LENGTH) }

/** `namespace:path` or a bare `path`; a bare path keeps [namespace] null (docs/SPEC.md §4). */
public data class QId(
    public val path: String,
    public val namespace: String? = null,
) {
    init {
        require(namespace == null || NAMESPACE.matches(namespace)) {
            "a namespace is lowercase letters, digits and _ . - only: \"$namespace\""
        }
        require(path.split(':').all(PATH_PART::matches)) {
            "an id path is lowercase letters, digits and _ . / - only: \"$path\""
        }
    }

    /** The written form: `namespace:path`, or [path] without a namespace. */
    public fun format(): String = namespace?.let { "$it:$path" } ?: path
}

/** Reads an id such as `minecraft:barrel`, `roseloot:dungeon` or a bare `plain`. */
internal class IdType :
    ScalarValueType<QId>(
        name = "id",
        schema =
            ValueSchema(
                "string",
                "An id such as minecraft:barrel or a bare plain.",
                "^[a-z0-9_.-]+(:[a-z0-9_./-]+)*$",
            ),
        expected = "an id",
        example = "minecraft:barrel",
    ) {
    override fun read(text: String): QId? {
        val parts = text.split(':')
        val path = parts.drop(1)
        val bare = parts.size == 1 && PATH_PART.matches(parts.first())
        val named = parts.size > 1 && NAMESPACE.matches(parts.first()) && path.all(PATH_PART::matches)
        return when {
            bare -> QId(parts.first())
            named -> QId(path.joinToString(":"), parts.first())
            else -> null
        }
    }

    override fun write(value: QId): String = value.format()
}

/** A tag written `#name`, such as `#manna:open`; [name] is without the leading `#` (docs/SPEC.md §4). */
@JvmInline public value class QTag(
    public val name: String,
) {
    init {
        require(TAG_NAME.matches(name)) { "a tag name is lowercase letters, digits and _ . / : - only: \"$name\"" }
    }

    /** The written form, with the leading `#`. */
    public fun format(): String = "#$name"
}

/** Reads a tag such as `#manna:open`. */
internal class TagType :
    ScalarValueType<QTag>(
        name = "tag",
        schema = ValueSchema("string", "A tag such as #manna:open.", "^#[a-z0-9_./:-]+$"),
        expected = "a tag",
        example = "#manna:open",
    ) {
    override fun read(text: String): QTag? {
        val name = text.removePrefix("#")
        return if (name.length < text.length && TAG_NAME.matches(name)) QTag(name) else null
    }

    override fun write(value: QTag): String = value.format()
}

/** Reads a time of day as `HH:mm`, such as `18:00`. */
internal class TimeType :
    ScalarValueType<LocalTime>(
        name = "time",
        schema = ValueSchema("string", "A time of day as HH:mm, such as 18:00.", "^([01][0-9]|2[0-3]):[0-5][0-9]$"),
        expected = "a time of day",
        example = "18:00",
    ) {
    override fun read(text: String): LocalTime? {
        TIME.matchEntire(text) ?: return null
        return LocalTime.of(text.substringBefore(':').toInt(), text.substringAfter(':').toInt())
    }

    override fun write(value: LocalTime): String =
        "${value.hour.toString().padStart(2, '0')}:${value.minute.toString().padStart(2, '0')}"
}

/** Reads a day of the week as `MON`..`SUN`, such as `SAT`. */
internal class DayOfWeekType :
    ScalarValueType<DayOfWeek>(
        name = "day-of-week",
        schema =
            ValueSchema(
                "string",
                "A day of the week as MON..SUN, such as SAT.",
                "^(MON|TUE|WED|THU|FRI|SAT|SUN)$",
            ),
        expected = "a day of the week",
        example = "SAT",
    ) {
    override fun read(text: String): DayOfWeek? = SHORT_DAYS[text]

    override fun write(value: DayOfWeek): String = value.name.take(DAY_NAME_LENGTH)
}
