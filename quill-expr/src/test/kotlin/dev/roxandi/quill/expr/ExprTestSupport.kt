package dev.roxandi.quill.expr

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RandomSource
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.testkit.SeededRandom
import dev.roxandi.quill.testkit.VirtualClock

internal val AT = SourcePos("things/box.yml", 3, 7)

/** A consumer class that only functions hand over, such as a location. */
internal class Place

/** Values of one evaluation by the name the context knows them by, such as `need(hunger)` or `drop.tier`. */
internal class FakeContext(
    private val values: Map<String, Any?> = emptyMap(),
    override val random: RandomSource = SeededRandom(1),
) : ExprContext {
    val asked = mutableListOf<String>()

    override fun value(
        name: String,
        args: List<Any>,
    ): Any? {
        val key = if (args.isEmpty()) name else "$name(${args.joinToString()})"
        asked += key
        return values[key]
    }
}

internal fun testScope() =
    ExprScope().apply {
        variable("online", Int::class)
        variable("light", Int::class)
        variable("trust", Double::class)
        variable("phase", String::class)
        variable("night", Boolean::class)
        variable("sheltered", Boolean::class)
        variable("hp", Int::class)
        objectVariable("drop", "tier" to String::class, "chance" to Double::class)
        function("players_near", listOf(Place::class, Double::class), Int::class)
        function("need", listOf(String::class), Double::class)
        allow("need", 0, "hunger", "thirst", "energy")
        function("shout", listOf(String::class), Boolean::class)
        function("mark", listOf(Any::class), Boolean::class)
        function("var", listOf(String::class), Any::class)
        nameArgument("var", 0)
        function("variant", listOf(String::class), Any::class)
        function("allow_if", listOf(Boolean::class), Boolean::class)
    }

internal class Compiling {
    val clock = VirtualClock()
    val warnings = mutableListOf<Diagnostic>()
    val diagnostics = DiagnosticSink()
    val compiler = ExpressionCompiler(testScope(), clock) { synchronized(warnings) { warnings += it } }

    fun condition(source: String) = compiler.condition(source, AT, diagnostics)

    fun formula(source: String) = compiler.formula(source, AT, diagnostics)
}
