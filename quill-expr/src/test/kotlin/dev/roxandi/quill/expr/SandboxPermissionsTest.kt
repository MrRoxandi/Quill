package dev.roxandi.quill.expr

import io.kotest.matchers.shouldBe
import org.apache.commons.jexl3.JexlException
import org.apache.commons.jexl3.MapContext
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-EXP-03")
class SandboxPermissionsTest {
    @Test
    fun `the sandbox permissions — only the view class and its methods`() {
        val view = ExprView::class.java
        val allowed = view.getMethod("random")
        val denied = String::class.java.getMethod("length")

        OnlyExprView.allow(view) shouldBe true
        OnlyExprView.allow(String::class.java) shouldBe false
        OnlyExprView.allow(view.`package`) shouldBe false
        OnlyExprView.allow(String::class.java.`package`) shouldBe false
        OnlyExprView.allow(allowed) shouldBe true
        OnlyExprView.allow(denied) shouldBe false
        OnlyExprView.allow(view, allowed) shouldBe true
        OnlyExprView.allow(view, denied) shouldBe false
        OnlyExprView.allow(String::class.java, denied) shouldBe false
        OnlyExprView.allow(view.getDeclaredField("accesses")) shouldBe false
        OnlyExprView.allow(
            view.getDeclaredConstructor(List::class.java, ExprContext::class.java),
        ) shouldBe false
        OnlyExprView.compose("java.lang", "java.io") shouldBe OnlyExprView
    }

    @Test
    fun `a public class of the same package — refused in an expression`() {
        val script = newSandbox().createExpression("box.declares('online')")
        assertThrows(JexlException::class.java) {
            script.evaluate(MapContext(mapOf("box" to ExprScope())))
        }
    }
}
