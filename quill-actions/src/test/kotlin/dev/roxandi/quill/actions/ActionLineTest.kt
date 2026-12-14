package dev.roxandi.quill.actions

import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-ACT-02")
class ActionLineTest {
    private val start = SourcePos("actions.yml", 2, 4)

    @Test
    fun `custom words retain argument positions across quoted and nested commas`() {
        val line = ActionLine(" go{a='x,y',b=min(1,2)} next", start)
        val word = checkNotNull(line.wordAt(line.skipSpaces(0)))
        assertEquals("go", word.value)
        val open = word.range.last + 1
        val end = checkNotNull(line.closing(open))
        val args = checkNotNull(line.arguments(open + 1, end - 1) { _, message -> error(message) })
        assertEquals(listOf("x,y", "min(1,2)"), args.map { (it.value as ScalarNode).value })
        assertEquals(start.copy(column = 8), args.first().keyAt)
        assertEquals(start.copy(column = 11), args.first().value.pos)
        assertEquals("next", line.text.substring(line.skipSpaces(end)))
    }

    @Test
    fun `an unfinished quote cannot silently drop the last argument`() {
        val line = ActionLine("a=1,b='bad", start)
        val errors = mutableListOf<SourcePos>()
        assertNull(line.arguments(0, line.text.length) { at, _ -> errors += at })
        assertEquals(listOf(start.copy(column = 8)), errors)
    }
}
