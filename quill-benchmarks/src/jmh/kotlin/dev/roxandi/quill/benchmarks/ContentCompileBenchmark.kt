package dev.roxandi.quill.benchmarks

import dev.roxandi.quill.core.Category
import dev.roxandi.quill.core.ContentCompiler
import dev.roxandi.quill.core.ContentSource
import dev.roxandi.quill.core.SchemaRegistry
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import org.openjdk.jmh.annotations.TearDown
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private const val FILE_COUNT = 200

// The templates and the file of docs/examples/things, with the `things` schema of its README.
private const val BASE_TEMPLATE = """config-version: 1
abstract: true
params:
  lock: 60s
  label: "base"
name: "Thing ${'$'}{label}"
lock: ${'$'}{lock}
size: 10
tags: [alpha, beta, gamma]
meta:
  color: "#c8a24a"
  shape: square
on:
  start:
    - say{text="start ${'$'}{label}"}
  finish:
    - say{text=bye}
"""

private const val LOUD_TEMPLATE = """config-version: 1
abstract: true
size: 20
on:
  start:
    - say{text=LOUD} ~1s
"""

private const val THING = """config-version: 1
extends: [templates/base, templates/loud]
params: { lock: %ds, label: box%d }
size: "*1.5"
tags+: [delta]
tags-: [beta]
meta!: { shape: circle }
weights:
  common: 60
  rare: "=online > 25 ? 10 : 0"
on:
  start+:
    - say{text="hello {player}"} ?online >= 2
  tick{every=5s}:
    - sequence:
        - say{text=one}
        - delay{t=2s}
        - say{text=two}
  finish: ~
"""

/**
 * Compiles 200 content files: each extends two templates, merges them with the suffixes of `docs/examples`, and is
 * validated against the `things` schema (target: under 300 ms). The files are written once per trial into a temporary
 * folder; the time includes reading them, as a reload does.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public open class ContentCompileBenchmark {
    private lateinit var root: Path
    private lateinit var compiler: ContentCompiler

    @Setup(Level.Trial)
    public fun setUp() {
        root = Files.createTempDirectory("quill-benchmarks")
        val things = root.resolve("things")
        things.resolve("templates").createDirectories()
        things.resolve("templates/base.yml").writeText(BASE_TEMPLATE)
        things.resolve("templates/loud.yml").writeText(LOUD_TEMPLATE)
        repeat(FILE_COUNT) { i -> things.resolve("box$i.yml").writeText(THING.format(i % 60 + 1, i)) }
        compiler = ContentCompiler(schemas())
    }

    @TearDown(Level.Trial)
    public fun tearDown() {
        Files.walk(root).use { paths ->
            // Deepest paths first, so that every folder is empty when it is deleted.
            paths.toList().sortedByDescending { it.nameCount }.forEach { Files.delete(it) }
        }
    }

    @Benchmark
    public fun compile200Files() = compiler.compile(ContentSource(root, listOf(Category("things", "things"))))

    private fun schemas(): SchemaRegistry =
        SchemaRegistry().apply {
            schema("things") {
                key("name", text())
                key("size", int(1..100))
                key("lock", duration())
                key("tags", list(text()))
                key("meta") {
                    key("color", color())
                    key("shape", choice("square", "circle"))
                }
                key("weights", map(text()))
                key("on", handlers(listOf("start", "tick", "finish")))
            }
        }
}
