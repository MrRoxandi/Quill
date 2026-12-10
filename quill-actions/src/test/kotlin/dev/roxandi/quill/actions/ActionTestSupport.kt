package dev.roxandi.quill.actions

import dev.roxandi.quill.core.Diagnostic
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RandomSource
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.YamlLoader
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.expr.ExprContext
import dev.roxandi.quill.expr.ExprScope
import dev.roxandi.quill.testkit.FakeActionHost
import dev.roxandi.quill.testkit.SeededRandom
import dev.roxandi.quill.testkit.VirtualClock

internal val VALUES = ValueRegistry()

/** The values of one evaluation by the name the context knows them by, such as `player` or `drop.id`. */
internal class MapContext(
    private val values: Map<String, Any?> = emptyMap(),
    override val random: RandomSource = SeededRandom(7),
) : ExprContext {
    override fun value(
        name: String,
        args: List<Any>,
    ): Any? = values[name]
}

/** The vocabulary of a consumer: two variables of the scope and the fields of `drop`. */
internal fun testScope(): ExprScope =
    ExprScope().apply {
        variable("online", Int::class)
        variable("count", Int::class)
        objectVariable("drop", "id" to String::class)
    }

/** The words the tests of this module know. */
internal fun testRegistry(): ActionRegistry =
    ActionRegistry().apply {
        mechanic(MechanicDef("say", mapOf("text" to VALUES.text)))
        mechanic(MechanicDef("sound", mapOf("s" to VALUES.id, "volume" to VALUES.decimal)))
        mechanic(MechanicDef("command", mapOf("cmd" to VALUES.text)))
        mechanic(MechanicDef("strike", targeters = setOf("self")))
        targeter(TargeterDef("self"))
        targeter(TargeterDef("here", mapOf("r" to VALUES.decimal)))
        targeter(TargeterDef("all"))
        event(EventDef("start", provides = mapOf("player" to String::class)))
        event(EventDef("tick", args = mapOf("every" to VALUES.duration)))
        event(EventDef("finish"))
        event(
            EventDef(
                "player_enter",
                args = mapOf("r" to VALUES.decimal),
                provides = mapOf("player" to String::class),
            ),
        )
    }

/** The node of [key] of a YAML document that a test wrote. */
internal fun nodeOf(
    yaml: String,
    key: String,
): RawNode {
    val loaded = YamlLoader.load("actions.yml", yaml)
    check(loaded.diagnostics.isEmpty()) { "the YAML of the test does not parse: ${loaded.diagnostics}" }
    return requireNotNull((loaded.root as MapNode)[key]) { "no $key in the YAML of the test" }
}

/** The YAML of an action list of one line. */
internal fun item(line: String): String = "items:\n  - $line"

/** The YAML of an action list: the first line starts the first action, the rest keep their own indentation. */
internal fun items(vararg lines: String): String = "items:\n  - " + lines.joinToString("\n")

/** The YAML of a document written line by line. */
internal fun doc(vararg lines: String): String = lines.joinToString("\n")

/** A source of randomness that always gives [value], so that a test of `random` and `chance` is exact. */
internal class FixedRandom(
    private val value: Double,
) : RandomSource {
    override fun nextDouble(): Double = value

    override fun nextInt(bound: Int): Int = 0

    override fun fork(key: Long): RandomSource = this
}

/** A compiler with its diagnostics and its clock, the way a consumer sets it up once per reload. */
internal class Harness(
    val scope: ExprScope = testScope(),
) {
    val diagnostics: DiagnosticSink = DiagnosticSink()
    val warnings: MutableList<Diagnostic> = ArrayList()
    val clock: VirtualClock = VirtualClock()
    val compiler: ActionCompiler =
        ActionCompiler(testRegistry(), scope, VALUES, clock) { warnings += it }
    val host: FakeActionHost = FakeActionHost(clock)
    val runtime: ActionRuntime = ActionRuntime { warnings += it }

    /** Everything reported so far. */
    val reports: List<Diagnostic> get() = diagnostics.diagnostics

    /** The codes reported so far, for a table of expectations. */
    val codes: List<String> get() = diagnostics.diagnostics.map { it.code.id }

    fun list(yaml: String): List<CompiledAction> = compiler.actions(nodeOf(yaml, "items"), diagnostics)

    fun single(yaml: String): CompiledAction? = list(yaml).singleOrNull()

    fun one(line: String): CompiledAction? = single(item(line))

    fun on(yaml: String): HandlerSet = compiler.compile(nodeOf(yaml, "on"), diagnostics)

    /** A context of an event, with [values] by the name an expression and a substitution read. */
    fun context(
        values: Map<String, Any?> = emptyMap(),
        event: String = "start",
        random: RandomSource = SeededRandom(7),
    ): ActionContext = ActionContext(event, MapContext(values, random))

    /** Compiles [yaml] and runs it once against [ctx]. */
    fun run(
        yaml: String,
        ctx: ActionContext = context(),
    ): List<CompiledAction> {
        val actions = list(yaml)
        runtime.run(actions, ctx, host)
        return actions
    }
}
