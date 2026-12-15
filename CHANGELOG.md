# Changelog

All notable changes to Quill are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[semantic versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.5.0] - 2026-12-16

### Added

- `quill-core`: `Category.namespacedIds`; a root file may write `id: namespace:path` when `path` is its own id from the path,
  so a consumer can keep `entities/crate.yml` with `id: demo:crate` outside a pack (R-CFG-02).

## [0.4.0] - 2026-12-14

### Added

- `ActionLine` and `ActionArgument` expose the action lexer for custom syntax with positioned arguments.
- `quill-expr`: `ExprScope.nameArgument(function, index)` accepts a bare name for an argument whose vocabulary is open,
  such as `var(alertness)` or `has_tag(resting)`, and passes it to the context as text (a tag without its `#`).

## [0.3.0] - 2026-12-11

### Added

- `quill-core`: `ValueRegistry.millis`, a real-time duration in whole milliseconds (`120ms`, `1.5s`, `1s200ms`) as
  `java.time.Duration`, for times shorter than a tick; a part of a millisecond is `QL-CFG-021` (R-VAL-07).
  The tick-based `duration` is unchanged.
- `quill-core`: the `Code` interface, which `DiagnosticCode` implements: a consumer reports its own codes
  (not starting with `QL-`) into the same `DiagnosticSink`.
- `quill-core`: `ContentCompiler(checks = …)` runs the consumer's checks on the whole compiled snapshot before
  it is returned, when the library found no error; an error there makes the snapshot null (R-CFG-16).
- `quill-testkit`: `FixtureLoader.at(root)` reads a consumer's own examples folder.
- `quill-core`: `SchemaRegistry.define(name) { … }` and `ref(name)`: a named section used by several keys and
  by itself, such as a provider that holds a provider; a `ref` to an undefined name throws in `compile` and in
  the JSON Schema export (R-SCM-06).
- `quill-core`: `exactlyOne(keys…)` in a section: exactly one of the keys, otherwise the new `QL-CFG-025`
  (R-SCM-07).
- `quill-core`: `key(name, defaults = true) { … }` (or `default = SectionDefaults`) fills an absent section
  with the defaults of its own keys (R-SCM-08).
- `quill-actions`: a delay may be shorter than a tick, such as `~120ms` or `delay{15ms}`.

### Changed

- `quill-core`: `Diagnostic.code` is a `Code` instead of a `DiagnosticCode`, and `ContentCompiler` has a fourth
  constructor parameter. Source compatible for a consumer that does not use an exhaustive `when` over
  `Diagnostic.code`; binary incompatible, so this goes into 0.3.0.
- `quill-actions`: `CompiledAction.delay` and `ActionHost.schedule` take a `java.time.Duration` instead of a
  `QDuration`; a host that schedules in ticks rounds a shorter delay up. `FakeActionHost` follows.
- `quill-core`: `SectionOf` has a second property `exactlyOne`.

## [0.2.1] - 2026-12-11

### Added

- Releases and commits are also available from JitPack as `com.github.MrRoxandi.Quill:<module>:<tag>`
  (`jitpack.yml`); Maven Central coordinates are unchanged.

### Fixed

- `quill-core`: folders and files whose name starts with a dot, such as the `.backup/` of a migration, are no
  longer read as content or patches.
- `quill-core`: a folder that cannot be listed is `QL-CFG-001` and is skipped instead of throwing.
- `quill-core`: a migration quotes text with `": "` or trailing spaces, and adds a key after a block scalar
  instead of inside it, so the written file reads back.
- `quill-core`: `ContentSource.files` follows the pack order (priority, then id).
- `quill-expr`: `tag("...")` takes only a tag name and escapes it, so a quote cannot close the literal.
- `quill-actions`: `random: []` is `QL-ACT-001` instead of running a mechanic named `random`.
- `quill-actions`: a `repeat:` map with a key other than `times` and `every` is `QL-ACT-001`.

### Changed

- `quill-core`: a second file of one category with the same id is the new `QL-CFG-003`, and the later one is
  left out.
- `quill-core`: a pack id must use only `a-z`, `0-9`, `_`, `.`, `-` (`QL-CFG-041`), and an `id:` that is not
  text is `QL-CFG-002`.
- `quill-core`: a parameter whose default is a color, time, day of week, cron, time window or distribution
  keeps that type, so a child value of another type is refused.
- `quill-core`: the exported JSON Schema allows unknown keys (they are warnings of the compiler) and writes
  YAML defaults as values.
- `quill-expr`: text starting with `minecraft:` is no longer shortened.
- `quill-actions`: an `on:` handler with any bad action is left out whole (R-ACT-05); a mechanic cannot be
  named `delay`; `HandlerSet.of` documents that handlers are chosen by event name only.

## [0.2.0] - 2026-12-11

### Added

- `quill-core`: `MergeRules` per `Category` (`Category(name, dir, rules)`): keys whose lists accumulate across
  templates and layers instead of replacing each other (R-CFG-14), and the path operations `override`, `add` and
  `remove` with transparent container keys (R-CFG-15). The defaults change nothing.
- `quill-core`: diagnostic `QL-CFG-015` for a path operation whose path does not exist.
- `quill-core`: warning `QL-CFG-014` for a parameter that only a descendant (a file with `extends` or a pack
  patch) declares and that no `${...}` of the chain uses; the hint names the closest parameter (R-CFG-06).
- `quill-core`: `pack.yml` takes `version` and `authors`, and `requires` may be a map with version ranges for
  packs (`packs:`) and for dependencies the consumer passes to `ContentSource` as `dependencies`; `PackInfo`
  exposes `version`, `authors` and the whole `pack.yml` as `root` for keys of the consumer (R-CFG-02, R-CFG-03).
- `quill-core`: the `curve` value type — a piecewise linear `Curve` of points `[x, y]` — and
  `Curve.parseNamed` for a map of named curves (R-EXP-09).
- `quill-expr`: `ExprScope.curves` declares `curve(name, x)` over a set of named curves; an unknown
  name is `QL-EXP-002` at compile time (R-EXP-09).
- `quill-actions`: `ActionCompiler.event` compiles one event string outside an `on:` block, and
  `ActionCompiler.actions(node, event, sink)` and `ActionCompiler.condition(node, event, sink)` compile
  in the scope of that event (R-ACT-05, R-ACT-06).

### Changed

- `quill-core`: `"*N"` multiplies every quantity, not only numbers: rates, ratios, durations, ranges and
  percentages, read with the consumer's units; a product that is not a valid value is `QL-CFG-021` (R-CFG-07).
  `Merger` and `LayerStack.merge` take the `ValueRegistry`, and `ContentCompiler` passes the one of its schemas.
- `quill-core`: `Category` has a third property `rules`; `Merger` takes an optional `accumulate` set and
  `LayerStack.merge` optional `rules`. Source calls compile as before; the binary signatures changed.
- `quill-core`: `QL-CFG-040` is reported once per unmet requirement, at that requirement, instead of once at
  the `requires` key; the hints of `QL-CFG-040` and `QL-CFG-041` changed.
- `quill-core`: the constructors of `ContentSource` and `PackInfo` gained parameters with defaults; source
  compatible, but code compiled against 0.1 must be recompiled.

## [0.1.1] - 2026-12-10

### Changed

- Releases are published to Maven Central under the group `io.github.mrroxandi.quill` and signed;
  GitHub Packages gets the same coordinates. The Kotlin packages stay `dev.roxandi.quill.*`.
  The 0.1.0 artifacts remain on GitHub Packages under `dev.roxandi.quill`.

## [0.1.0] - 2026-12-10

### Added

- `quill-core`: a YAML 1.2 loader that keeps the file, line and column of every node, `RawNode` trees,
  diagnostics with `QL-...` codes, content sources with `pack.yml` and per-pack ids.
- `quill-core`: templates with `extends` and `${...}` parameters, merging with per-key suffixes,
  consumer layers and pack patches.
- `quill-core`: value types — durations, rates, ratios, ranges, distributions, chances, ids, tags,
  colors, times of day, days of the week, cron expressions and time windows — with units a consumer adds.
- `quill-core`: the Kotlin schema DSL, validation, the JSON Schema export, `ContentCompiler` with its
  atomic `ContentSnapshot`, and config migrations.
- `quill-expr`: shorthand translation to JEXL 3, `ExprScope`, typed `CompiledExpr`, the `all`/`any`/`not`
  condition groups and the sandbox of `JexlPermissions` and `JexlFeatures`; a bad expression never
  throws at a caller.
- `quill-actions`: action strings with placeholders and `?`/`!`/`~` modifiers, the `sequence`, `random`,
  `chance`, `repeat` and `if` blocks, `ActionRegistry`, `on:` blocks as `HandlerSet` and `ActionRuntime`
  over an `ActionHost`.
- `quill-testkit`: `VirtualClock`, `SeededRandom`, `GoldenFile` with `-Pgolden.update=true`,
  `FixtureLoader` for `docs/examples/**`, `DiagnosticsAssert` and `FakeActionHost`.
- Architecture tests for the rules of `docs/TESTING.md` §5: no platform imports, module layers,
  third-party APIs kept at home, clocks and randomness, KDoc on public types, stateless singletons,
  and diagnostic codes known to `docs/SPEC.md` §9.
- Repository scaffolding: six Gradle modules, build-logic with the `quill.kotlin`, `quill.test`,
  `quill.publish` and `quill.coverage` convention plugins, detekt and ktlint.
- `LICENSE` (GPL-3.0-or-later), README, changelog and editor configuration.
- Coverage thresholds per module in `gradle/coverage-thresholds.toml`, read by the build; the
  `checkCoverageConfig` task fails when a module has no tests.
- GitHub Actions: lint, tests, architecture tests, coverage with a pull-request comment, build,
  and a check that the four published artifacts reach the local Maven repository.
- `binary-compatibility-validator` with the `api/*.api` dumps of `quill-core`, `quill-expr`,
  `quill-actions` and `quill-testkit`, checked by `apiCheck` in `build`.
- Releases to GitHub Packages and a `release` workflow that runs on a `v*` tag: version check, build,
  publish and a GitHub release with the notes of this file.
- JMH benchmarks for the four targets of `docs/TESTING.md` §6, a baseline in
  `quill-benchmarks/baseline.json` and a nightly workflow that fails on a regression of more than 20 %.
- Diagnostics for content that used to be skipped or crash the load: an empty key, an unreadable
  file (`QL-CFG-001`), a second pack with an id already in use (`QL-CFG-041`) and a pack patch that
  matches no file (`QL-CFG-042`).
- A limit of 10 000 actions per action list with every `repeat` unrolled (`QL-ACT-001`).
- Registration checks: a schema default its type does not accept, and two config migrations from
  the same version, are refused.

[Unreleased]: https://github.com/MrRoxandi/Quill/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/MrRoxandi/Quill/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/MrRoxandi/Quill/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/MrRoxandi/Quill/compare/v0.2.1...v0.3.0
[0.2.1]: https://github.com/MrRoxandi/Quill/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/MrRoxandi/Quill/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/MrRoxandi/Quill/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/MrRoxandi/Quill/releases/tag/v0.1.0
