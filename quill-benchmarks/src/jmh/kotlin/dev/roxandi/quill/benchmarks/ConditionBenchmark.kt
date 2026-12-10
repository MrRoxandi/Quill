package dev.roxandi.quill.benchmarks

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RandomSource
import dev.roxandi.quill.core.SeededRandom
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.SystemClock
import dev.roxandi.quill.expr.CompiledExpr
import dev.roxandi.quill.expr.ExprContext
import dev.roxandi.quill.expr.ExprScope
import dev.roxandi.quill.expr.ExpressionCompiler
import dev.roxandi.quill.expr.test
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import java.util.concurrent.TimeUnit

/** A compiled condition evaluated with a ready context: the cost of one check of a tick (target: under 1 µs). */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public open class ConditionBenchmark {
    private lateinit var condition: CompiledExpr<Boolean>
    private val context: ExprContext =
        object : ExprContext {
            override val random: RandomSource = SeededRandom(1)

            override fun value(
                name: String,
                args: List<Any>,
            ): Any? =
                when (name) {
                    "online" -> ONLINE
                    "tps" -> TPS
                    else -> null
                }
        }

    @Setup
    public fun setUp() {
        val scope =
            ExprScope().apply {
                variable("online", Int::class)
                variable("tps", Int::class)
            }
        val compiler = ExpressionCompiler(scope, SystemClock()) { }
        val at = SourcePos("benchmarks/condition.yml", 1, 1)
        condition =
            requireNotNull(compiler.condition("online >= 10 && tps >= 18", at, DiagnosticSink())) {
                "the benchmark condition does not compile"
            }
    }

    @Benchmark
    public fun evaluate(): Boolean = condition.test(context)

    private companion object {
        const val ONLINE = 12
        const val TPS = 19
    }
}
