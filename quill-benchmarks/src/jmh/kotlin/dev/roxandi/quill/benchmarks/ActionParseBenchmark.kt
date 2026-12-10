package dev.roxandi.quill.benchmarks

import dev.roxandi.quill.actions.ActionCompiler
import dev.roxandi.quill.actions.ActionRegistry
import dev.roxandi.quill.actions.CompiledAction
import dev.roxandi.quill.actions.MechanicDef
import dev.roxandi.quill.actions.TargeterDef
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.SystemClock
import dev.roxandi.quill.core.YamlLoader
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.expr.ExprScope
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import java.util.concurrent.TimeUnit

/** Parsing of 1000 action strings, the way a consumer compiles its `on:` blocks at reload (target: under 50 ms). */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public open class ActionParseBenchmark {
    private lateinit var compiler: ActionCompiler
    private lateinit var nodes: RawNode

    @Setup
    public fun setUp() {
        val values = ValueRegistry()
        val registry =
            ActionRegistry().apply {
                mechanic(MechanicDef("say", mapOf("text" to values.text)))
                mechanic(MechanicDef("sound", mapOf("s" to values.id, "volume" to values.decimal)))
                mechanic(MechanicDef("command", mapOf("cmd" to values.text)))
                targeter(TargeterDef("here", mapOf("r" to values.decimal)))
                targeter(TargeterDef("all"))
            }
        val scope = ExprScope().apply { variable("online", Int::class) }
        compiler = ActionCompiler(registry, scope, values, SystemClock()) { }
        val loaded = YamlLoader.load("benchmarks/actions.yml", actionList())
        nodes = checkNotNull(loaded.root) { "the benchmark action list does not parse: ${loaded.diagnostics}" }
    }

    @Benchmark
    public fun parse1000(): List<CompiledAction> = compiler.actions(nodes, DiagnosticSink())

    /** A YAML list of 1000 action strings, four shapes in turn: plain, targeted, conditional and delayed. */
    private fun actionList(): String =
        (0 until ACTION_COUNT).joinToString("\n") { i ->
            val line =
                when (i % 4) {
                    0 -> "say{text=hello$i}"
                    1 -> "sound{s=entity.generic.explode, volume=2} @here{r=4} ?online > 1 ~2s"
                    2 -> "command{cmd=give$i} @all ?online >= 2"
                    else -> "say{text=wait$i} ~1s"
                }
            "- $line"
        }

    private companion object {
        const val ACTION_COUNT = 1000
    }
}
