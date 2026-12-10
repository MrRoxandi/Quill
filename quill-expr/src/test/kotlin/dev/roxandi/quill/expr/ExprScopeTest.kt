package dev.roxandi.quill.expr

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ExprScopeTest {
    @Test
    fun `registration — a name is registered once and never shadows a keyword`() {
        val scope = ExprScope()
        scope.variable("online", Int::class)
        scope.function("near", returns = Boolean::class)

        assertThrows(IllegalArgumentException::class.java) { scope.variable("online", Int::class) }
        assertThrows(IllegalArgumentException::class.java) { scope.variable("near", Int::class) }
        assertThrows(IllegalArgumentException::class.java) { scope.function("near", returns = Boolean::class) }
        assertThrows(IllegalArgumentException::class.java) { scope.variable("for", Int::class) }
        assertThrows(IllegalArgumentException::class.java) { scope.variable("random", Int::class) }
        assertThrows(IllegalArgumentException::class.java) { scope.variable("no dots.here", Int::class) }
    }

    @Test
    fun `an object variable — each field declared once`() {
        val scope = ExprScope()
        scope.objectVariable("drop", "tier" to String::class, "chance" to Double::class)

        assertThrows(IllegalArgumentException::class.java) {
            scope.objectVariable("drop", "tier" to String::class)
        }
        assertThrows(IllegalArgumentException::class.java) {
            scope.objectVariable("box", "tier" to String::class, "tier" to Double::class)
        }
        assertThrows(IllegalArgumentException::class.java) {
            scope.objectVariable("box", "no.dots" to String::class)
        }
    }

    @Test
    fun `allowed values — belong to a declared argument`() {
        val scope = ExprScope()
        scope.function("need", listOf(String::class), Double::class)

        assertThrows(IllegalArgumentException::class.java) { scope.allow("unknown", 0, "a") }
        assertThrows(IllegalArgumentException::class.java) { scope.allow("need", 1, "a") }
        assertThrows(IllegalArgumentException::class.java) { scope.allow("need", 0) }
        assertThrows(IllegalArgumentException::class.java) { scope.allow("need", 0, "no dots") }
        scope.allow("need", 0, "hunger")
        scope.allow("need", 0, "thirst")
        scope.allowed("need", 0) shouldBe setOf("hunger", "thirst")
    }

    @Test
    fun `a copy — keeps every declaration and takes new ones alone`() {
        val common = ExprScope()
        common.variable("online", Int::class)
        common.objectVariable("drop", "tier" to String::class)
        common.function("need", listOf(String::class), Double::class)
        common.allow("need", 0, "hunger")

        val event = common.copy()
        event.variable("player", String::class)

        event.declares("player") shouldBe true
        common.declares("player") shouldBe false
        common.declares("online") shouldBe true
        common.declares("drop") shouldBe true
        common.declares("need") shouldBe false
        event.variable("drop")?.fields?.keys shouldBe setOf("tier")
        event.allowed("need", 0) shouldBe setOf("hunger")
    }

    @Test
    fun `a Kotlin type — the type of the expression`() {
        typeOf(Int::class) shouldBe ExprType.NUMBER
        typeOf(Long::class) shouldBe ExprType.NUMBER
        typeOf(Double::class) shouldBe ExprType.NUMBER
        typeOf(Boolean::class) shouldBe ExprType.BOOL
        typeOf(String::class) shouldBe ExprType.TEXT
        typeOf(CharSequence::class) shouldBe ExprType.TEXT
        typeOf(Place::class) shouldBe ExprType.ANY
    }
}
