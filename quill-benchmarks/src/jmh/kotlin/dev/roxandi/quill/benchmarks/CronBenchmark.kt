package dev.roxandi.quill.benchmarks

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.CronExpr
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** The next moment of a cron expression that skips days and hours (target: under 5 µs). */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public open class CronBenchmark {
    private lateinit var cron: CronExpr
    private lateinit var after: ZonedDateTime

    @Setup
    public fun setUp() {
        cron =
            requireNotNull(
                CronExpr.parse("*/15 9-17 * * MON-FRI", SourcePos("benchmarks/cron.yml", 1, 1), DiagnosticSink()),
            ) { "the benchmark cron expression does not parse" }
        after = ZonedDateTime.of(LocalDateTime.of(2026, 1, 5, 17, 52), ZoneId.of("UTC"))
    }

    @Benchmark
    public fun next(): ZonedDateTime = cron.next(after)
}
