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
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange">
</p>

> **Status:** the 0.1 scope is complete and unreleased. YAML with positions, content sources and packs,
> value types, cron and time windows, templates with merging, schemas, sandboxed expressions, action
> strings and `on:` blocks are in place. The contract is [docs/SPEC.md](docs/SPEC.md).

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

## Modules

| Module                     | Purpose                                                                          |
| -------------------------- | -------------------------------------------------------------------------------- |
| `quill-core`               | YAML with positions, sources and packs, value types, templates, merging, schemas |
| `quill-expr`               | JEXL compilation, sandbox and typed scope                                        |
| `quill-actions`            | Action strings, `on:` blocks and the action runtime                              |
| `quill-testkit`            | Virtual clock, seeded randomness, golden files, fixtures, diagnostic assertions  |
| `quill-architecture-tests` | The architecture rules of [docs/TESTING.md](docs/TESTING.md) §5                  |
| `quill-benchmarks`         | JMH benchmarks and the performance baseline                                      |

## Using Quill

Releases are published to [GitHub Packages](https://github.com/MrRoxandi/Quill/packages). GitHub asks
for credentials even for a public package: the build reads `GITHUB_ACTOR` and `GITHUB_TOKEN`, where the
token needs the `read:packages` scope.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://maven.pkg.github.com/MrRoxandi/Quill") {
            name = "GitHubPackages"
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
}
```

```kotlin
dependencies {
    implementation("dev.roxandi.quill:quill-core:0.1.0")    // YAML, sources, value types, schemas
    implementation("dev.roxandi.quill:quill-expr:0.1.0")    // JEXL expressions
    implementation("dev.roxandi.quill:quill-actions:0.1.0") // action strings and `on:` blocks
    testImplementation("dev.roxandi.quill:quill-testkit:0.1.0")
}
```

`quill-actions` brings `quill-core` and `quill-expr`, and `quill-testkit` brings all three, so a plugin
usually names only the ones it uses directly.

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
// A unit of the game, a schema of the `drops` category, and the content itself.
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
val snapshot = result.snapshot ?: error(result.diagnostics.joinToString("\n"))
val drops = snapshot.of("drops")
```

`ContentCompiler` reports every problem as a `Diagnostic` with the file, line, column and a `QL-...`
code (see [docs/SPEC.md](docs/SPEC.md) §9); a consumer translates the codes into its own messages.
The public API is checked by `./gradlew apiCheck` and a release under 1.0 may break it with an entry in
[CHANGELOG.md](CHANGELOG.md).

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

