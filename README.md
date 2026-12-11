<p align="center">
  <img src="assets/quill-logo.webp" width="150" alt="Quill logo">
</p>

<h1 align="center">Quill</h1>

<p align="center">
  Configuration and DSL for Kotlin plugins: YAML 1.2 with node positions, templates and merging,
  value types, schemas with diagnostics, sandboxed expressions and action strings.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/Quill/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/Quill/actions/workflows/build.yml/badge.svg"></a>
  <a href="https://github.com/MrRoxandi/Quill/releases"><img alt="Release" src="https://img.shields.io/github/v/release/MrRoxandi/Quill"></a>
  <a href="https://central.sonatype.com/namespace/io.github.mrroxandi.quill"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/io.github.mrroxandi.quill/quill-core"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange">
</p>

> **Status:** 0.1.0 is the first release. Quill is pre-1.0, so the API may still change; every change
> that breaks it is listed in [CHANGELOG.md](CHANGELOG.md). The contract is [docs/SPEC.md](docs/SPEC.md).

## What Quill is

Quill is the shared configuration layer of Roxandi's plugins: a library that loads YAML, validates it
and turns it into typed objects a plugin can use. It gives a plugin:

- a YAML loader that remembers the file, line and column of every node, so an error points at the
  exact key instead of "something is wrong somewhere";
- templates with `extends`, `${...}` parameters, merging with per-key suffixes, consumer layers and
  pack patches;
- value types, from durations and time windows to cron expressions;
- schemas with English diagnostics and stable `QL-...` codes a consumer can translate;
- sandboxed [Apache Commons JEXL 3](https://commons.apache.org/proper/commons-jexl/) expressions with
  type checking at compile time and evaluation that never throws at a caller;
- action strings such as `sound{s=entity.generic.explode} @here ?!quiet` and `on:` blocks.

Quill knows nothing about Minecraft: there is not a single Bukkit, Paper or Adventure import. The
consumer registers its own value types, functions, events and mechanics.

## A taste of the config

A template declares parameters with defaults and marks itself `abstract`, so it is only compiled as
part of the files that extend it (`templates/base.yml`):

```yaml
config-version: 1
abstract: true
params:
  lock: 60s
  label: "base"
name: "Thing ${label}"
lock: ${lock}
size: 10
tags: [alpha, beta, gamma]
on:
  start:
    - say{text="start ${label}"}
  finish:
    - say{text=bye}
```

A file extends the template, overrides its parameters and merges into it with suffixes (`box.yml`):

```yaml
config-version: 1
extends: [templates/base]
params: { lock: 90s, label: box }
size: "*1.5"            # 10 * 1.5 = 15
tags+: [delta]          # appended to the inherited list
tags-: [beta]           # removed from it
on:
  start+:               # added to the inherited start actions
    - say{text="hello {player}"} ?online >= 2
  finish: ~             # the inherited handler is deleted
```

The full set of rules is in [docs/SPEC.md](docs/SPEC.md); more examples are in
[docs/examples/](docs/examples/README.md).

## Modules

| Module                     | Purpose                                                                          |
| -------------------------- | -------------------------------------------------------------------------------- |
| `quill-core`               | YAML with positions, sources and packs, value types, templates, merging, schemas |
| `quill-expr`               | JEXL compilation, sandbox and typed scope                                        |
| `quill-actions`            | Action strings, `on:` blocks and the action runtime                              |
| `quill-testkit`            | Virtual clock, seeded randomness, golden files, fixtures, diagnostic assertions  |
| `quill-architecture-tests` | The architecture rules of [docs/TESTING.md](docs/TESTING.md) §5                  |
| `quill-benchmarks`         | JMH benchmarks of the [performance targets](docs/TESTING.md#6-benchmarks), not published |

## Using Quill

Releases are published to Maven Central, so no extra repository is needed:

```kotlin
dependencies {
    implementation("io.github.mrroxandi.quill:quill-core:0.2.0")    // YAML, sources, value types, schemas
    implementation("io.github.mrroxandi.quill:quill-expr:0.2.0")    // JEXL expressions
    implementation("io.github.mrroxandi.quill:quill-actions:0.2.0") // action strings and `on:` blocks
    testImplementation("io.github.mrroxandi.quill:quill-testkit:0.2.0")
}
```

`quill-actions` brings `quill-core` and `quill-expr`, and `quill-testkit` brings all three, so a plugin
usually names only the ones it uses directly.

A new release takes a while to reach Maven Central. [JitPack](https://jitpack.io/#MrRoxandi/Quill) has any tag
(or commit) as soon as it is pushed: the first request builds it, which takes a few minutes. The group differs
and the version is the tag itself:

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    implementation("com.github.MrRoxandi.Quill:quill-core:v0.2.0")
}
```

Do not mix the two groups in one build: they are the same classes under different coordinates.

snakeyaml-engine (`quill-core`) and Apache Commons JEXL 3 (`quill-expr`) are `implementation`
dependencies, but their classes still end up in a plugin jar that bundles Quill. Relocate both packages
in your shadow configuration, otherwise the plugin clashes with any other plugin that ships a different
version of them:

```kotlin
tasks.shadowJar {
    relocate("org.snakeyaml.engine", "com.example.plugin.libs.snakeyaml")
    relocate("org.apache.commons.jexl3", "com.example.plugin.libs.jexl")
}
```

The library is wired once, at startup: register the value types and the schemas of the content
categories, then compile the content root and its packs.

```kotlin
import dev.roxandi.quill.core.Category
import dev.roxandi.quill.core.ContentCompiler
import dev.roxandi.quill.core.ContentSource
import dev.roxandi.quill.core.SchemaRegistry
import dev.roxandi.quill.core.value.ValueRegistry
import java.nio.file.Path

// A duration unit of the plugin, a schema of the `drops` category, and the content itself.
val values = ValueRegistry()
values.registerDurationUnit("gd", ticks = 24_000)

val schemas = SchemaRegistry(values)
schemas.schema("drops") {
    key("name", text(), required = true)
    key("amount", int(1..64), default = 1)
    key("cooldown", duration())
}

val source = ContentSource(
    root = Path.of("plugins", "Example", "content"),
    categories = listOf(Category("drops", "drops")),
)
val result = ContentCompiler(schemas).compile(source)
val snapshot = result.snapshot ?: error(
    result.diagnostics.joinToString("\n") { "${it.pos.file}:${it.pos.line}:${it.pos.column} ${it.code.id} ${it.message}" },
)
val drops = snapshot.of("drops") // List<CompiledObject>
```

`ContentCompiler` reports every problem as a `Diagnostic` with the file, line, column and a `QL-...`
code (see [docs/SPEC.md](docs/SPEC.md) §9); a consumer translates the codes into its own messages.
When the content has an error, `snapshot` is null and the previous snapshot stays in use.
The public API is checked by `./gradlew apiCheck` and a release under 1.0 may break it with an entry in
[CHANGELOG.md](CHANGELOG.md).

## Performance

The targets are in [docs/TESTING.md §6](docs/TESTING.md#6-benchmarks). The baseline below is one JMH run
on one developer machine, so absolute numbers on other hardware will differ. The nightly workflow
compares every benchmark with [quill-benchmarks/baseline.json](quill-benchmarks/baseline.json) and fails
when one is more than 20 % slower.

| Operation                                                   | Target   | Baseline           |
| ----------------------------------------------------------- | -------- | ------------------ |
| Evaluating a simple condition (`online >= 10 && tps >= 18`) | < 1 µs   | 198 ns             |
| Compiling 200 example files with merging                    | < 300 ms | 27.8 ms            |
| Parsing 1000 action strings                                 | < 50 ms  | 20.9 ms            |
| `CronExpr.next`                                             | < 5 µs   | 768 ns             |

## Requirements

- Java 21
- Nothing else: the Gradle wrapper is in the repository

## Building

```bash
./gradlew build                  # compile, tests, detekt, ktlint, coverage thresholds
./gradlew :quill-core:test      # tests of one module
./gradlew publishToMavenLocal   # four artifacts with their POMs into ~/.m2
```

## Documentation

- [docs/SPEC.md](docs/SPEC.md) — the contract: rules, public types and `QL-...` diagnostic codes
- [docs/TESTING.md](docs/TESTING.md) — coverage thresholds, architecture rules and benchmarks
- [docs/examples/](docs/examples/README.md) — reference YAML used by the tests as fixtures

The code, the public API, the diagnostics and the documentation are English.

## License

Quill is licensed under the GNU General Public License v3.0 or later. See [LICENSE](LICENSE).
Copyright (C) 2026 Roxandi.

