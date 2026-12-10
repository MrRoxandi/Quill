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

> **Status:** early development, not released yet. YAML with positions, content sources and packs,
> value types, cron and time windows, and sandboxed expressions are in place; templates, merging,
> schemas and action strings are being ported. The contract is [docs/SPEC.md](docs/SPEC.md).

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

