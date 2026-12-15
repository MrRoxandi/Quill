# Quill specification

The library contract for the plugins that build on Quill. Rules with `R-…` codes are checked by tests tagged with the code. If a consumer needs something that is not described here, the change goes into this document first, not into a local workaround.

Principle: Quill gives the **mechanism** (parsing, merging, types, expressions, actions), the consumer gives the **vocabulary** (its own file categories, schema keys, functions, variables, mechanics, events, time units).

## 1. Modules and public interfaces

| Module | Package | Main |
| --- | --- | --- |
| `quill-core` | `dev.roxandi.quill.core` | `SourcePos`, `RawNode`, `Diagnostic`, `DiagnosticSink`, `YamlLoader`, `ContentSource`, `Category`, `MergeRules`, `TemplateResolver`, `Merger`, `ValueType<T>`, `ValueRegistry`, value types (§4), `SchemaScope`, `SchemaRegistry`, `JsonSchemaExporter`, `ContentCompiler`, `ContentSnapshot`, `CompileResult`, `ConfigMigration`, `ConfigMigrator`, `Clock`, `RandomSource` |
| `quill-expr` | `dev.roxandi.quill.expr` | `ExprEngine`, `ExprScope` (variables and functions with types), `CompiledExpr<T>`, `ShorthandTranslator`, `ExprContext` |
| `quill-actions` | `dev.roxandi.quill.actions` | `ActionParser`, `MechanicDef`, `TargeterDef`, `EventDef`, `ActionRegistry`, `CompiledAction`, `ActionPlan`, `HandlerSet`, `ActionRuntime`, `ActionHost` |
| `quill-testkit` | `dev.roxandi.quill.testkit` | `VirtualClock`, `SeededRandom`, `GoldenFile`, `FixtureLoader`, `DiagnosticsAssert`, `FakeActionHost` |

Dependencies: `quill-expr` → `quill-core`; `quill-actions` → `quill-core`, `quill-expr`; `quill-testkit` → all three.

`Clock` is the only source of time: `nowMillis`, `zone`, `ticks`; a tick is 50 ms (`MILLIS_PER_TICK`), 20 ticks per second, a different rate at a consumer means its own `Clock` implementation. `RandomSource` is the only source of randomness: `nextDouble()`, `nextInt(bound)` uniformly in `[0, bound)`, `fork(key: Long)` gives a stream that depends only on the seed and the key, not on the previous draws.

```text
Consumer (a plugin)
  ├─ registers categories: drops/, loot/, schedules/ …       → ContentCompiler
  ├─ registers key schemas                                   → SchemaRegistry
  ├─ registers expression functions and variables            → ExprScope
  ├─ registers mechanics, targeters, events                  → ActionRegistry
  └─ gets a ContentSnapshot (immutable) + a list of Diagnostic
```

## 2. Sources and YAML (R-CFG-01…03)

- **R-CFG-01.** The parser is snakeyaml-engine (YAML 1.2). `on`, `yes`, `no`, `off` are strings, not booleans. Every `RawNode` (`MapNode`, `ListNode`, `ScalarNode`) stores a `SourcePos(file, line, column)`; lines and columns start at 1.
- **R-CFG-02.** `ContentSource` is a tree of files: the plugin root folder and the pack folders. The consumer registers `Category(name = "drops", dir = "drops")`. The id of a file = the path from the category root without the extension, separator `/`: `drops/templates/sky_crate.yml` → `templates/sky_crate`. The `id:` key inside is optional; a local entry (`frost`) and an entry with a pack prefix (`winter:frost`) are allowed, a mismatch with the path is `QL-CFG-002`, and so is an `id:` that is not text; a category created with `namespacedIds = true` also lets a root file (not a pack file) write `namespace:path`, where `path` is the id from its path and `namespace` follows the pack id rule, and the file then has that id (`entities/crate.yml` with `id: demo:crate`); a second file of one category with the same id is `QL-CFG-003` and is left out. Folders and files whose name starts with a dot (such as the `.backup/` of a migration) are not content. A folder that cannot be listed is `QL-CFG-001` and is skipped. A pack is described by `pack.yml`: `id` (by default — the pack folder name, which must follow the same rule: only `a-z`, `0-9`, `_`, `.`, `-`), `priority` (an integer, default 0), `version` (optional, a dotted version such as `1.2.0`), `authors` (optional, a list of strings), `requires` (below). Other keys (for example `assets`) are the consumer's: Quill does not check them, and `PackInfo.root` gives the whole `pack.yml` tree to read them. An empty `pack.yml` is a pack with default values; a bad `pack.yml` (not a map, `priority` not an integer, `version` not a dotted version, `authors` not a list of strings, `requires` of another shape, a malformed version range) is `QL-CFG-041` at the bad value, the pack is not loaded; so is a pack whose id an earlier pack folder (in name order) already uses, also `QL-CFG-041`.

```yaml
id: dragons
version: 1.2.0
authors: [Roxandi]
requires:
  engine: ">=0.4"                    # a dependency the consumer describes
  models: "*"
  packs: { fantasy_base: ">=1.0" }   # packs, with version ranges
assets: { models: models/ }          # a key of the consumer
priority: 10
```

- **R-CFG-03.** A pack file gets the pack prefix: `packs/winter/drops/frost.yml` → `winter:frost`. References without a prefix are looked up first in their own pack, then in the root. `requires` is either a list of pack ids (any version) or a map: `packs:` maps pack ids to version ranges, and every other key is a dependency of the consumer with its range. The consumer passes its dependencies to `ContentSource` as `dependencies`: a name → its version, or → null when the dependency is present and its version unknown. A range is `*` (anything, even no version) or one or more comparators separated by spaces, all of which must hold: `>=1.0`, `>1`, `<=2`, `<2.0`, `=1.2.0`, `1.2.0` (exact). Versions compare numerically part by part, a missing part is 0 (`1.2` = `1.2.0`); there is no pre-release ordering. Of a dependency version only the leading dotted number counts (`2.1.0-SNAPSHOT` is `2.1.0`); one without it, like a pack without `version`, satisfies only `*`. The `requires` chain is resolved regardless of folder order; a cycle, a missing pack or dependency, or a version out of the range leaves the pack unloaded — `QL-CFG-040` at every requirement that does not hold (the list item or the map key), with the reason.

## 3. Templates and merging (R-CFG-04…09, R-CFG-14, R-CFG-15)

- **R-CFG-04.** `extends: [a, b]` is applied left to right, on matching keys the last one wins (unless the key accumulates, R-CFG-14); then the file itself. A reference is an id in the same category. A cycle is `QL-CFG-010` with the cycle path; an unknown template is `QL-CFG-012`.
- **R-CFG-05.** `abstract: true` marks a template: it is compiled only as part of its descendants and does not get into the consumer's object lists.
- **R-CFG-06.** `params:` of a template declare parameters with default values; a descendant sets its own `params` (merge by keys). Substitution `${name}` works in any string value and as a whole node value (`lock: ${lock}` takes the type of the parameter value). An unknown `${…}` is `QL-CFG-011`. The type of a parameter is inferred from the default value; a mismatch is `QL-CFG-021`. Constants `${name}` are also taken from the consumer's constants map (for example, `config.yml → constants`); a template parameter overrides a constant. A parameter that only a descendant declares (the compiled file when it has `extends`, or a pack patch of that file) and that no `${…}` of the chain uses is warning `QL-CFG-014` at its name — most likely a misspelled parameter of a template; the hint names the closest declared or used parameter. A parameter that a template of the chain (or a patch of a template) declares is a default and is never this warning, used or not; neither is one of a file without `extends`. An `abstract: true` file gets no such warning, since its descendants may be the ones that use it.
- **R-CFG-07.** Merging: maps go deep; lists and scalars are replaced. Key suffixes:

| Entry | Result |
| --- | --- |
| `list: [a]` | replace the list |
| `list+: [b]` | append to the end |
| `list-: [a]` | remove the elements (compared by normalized value) |
| `map!: {…}` | replace the map entirely |
| `key: ~` | delete the inherited key |
| `num: "*1.5"` | multiply the inherited quantity |
| `num: "+5"`, `num: "-5"` | add to, subtract from the inherited number |

  A suffix on a key that the parent does not have is warning `QL-CFG-013`, the value is applied as usual.

  `"*N"` multiplies numbers, rates and ratios (the amount only: `4/h` → `6/h`, `6/4b` → `9/4b`), durations, ranges of numbers and of durations (both ends) and percentages (`5%` → `7.5%`). The inherited text is read by the types of `ValueRegistry`, so the consumer's duration and ratio units work, and the product is written in the form of its type (`1h30m` times 1.5 is `135m`); a percentage stays a percentage. A share written as a number (`0.8`) is multiplied as a plain number: the bounds of a chance are checked by the schema of the field. The product is not rounded: a duration that is not a whole number of ticks, a percentage above 100 and a product that does not fit its type are `QL-CFG-021`, as are `"*N"` over a value of another kind (text, id, formula, distribution) and over no inherited value at all (the key is then not set). `"+N"` and `"-N"` change only numbers; anything else above them is `QL-CFG-021`. On `QL-CFG-021` the inherited value stays.
- **R-CFG-08.** Layers: the consumer passes an ordered list of layers (`defaults` → templates by `extends` → the file → its own extra layers, for example `worlds/<world>.yml`). Quill applies R-CFG-07 to every layer in order.
- **R-CFG-09.** Pack patches: `packs/<id>/patches/<category>/<file id>.yml` are applied to a file of another pack by R-CFG-07, in the order of pack `priority` (`pack.yml`), on a tie by pack id. The patch target is written as `<category>/<file>.yml` for a file of the root and as `<pack>/<category>/<file>.yml` for a file of a pack; a first part counts as a pack only when that pack is loaded. A patch is applied as a layer right after the file it patches, so a patched template passes the change to its children. A patch whose target matches no file of the content is `QL-CFG-042`, reported at the patch; the content is not replaced.
- **R-CFG-14.** A category may name keys whose lists accumulate: `Category("behaviors", "behaviors", MergeRules(accumulate = setOf("transitions", "interrupts")))`. Such a key, in a map at any depth (not inside list elements), appends its list to the inherited one in every layer of R-CFG-08 (templates in `extends` order, the file, pack patches, consumer layers), as if it were written `key+:`, and without `QL-CFG-013` when nothing is inherited. `key!:` replaces the list, `key: ~` deletes it (a later layer starts a new list), `key+:` appends as usual and `key-:` removes elements; `key:` and `key+:` in one map apply one after the other. When the value or the inherited value is not a list, R-CFG-07 applies unchanged. By default no key accumulates.
- **R-CFG-15.** With `MergeRules(pathOps = true)` the top-level keys `override`, `add` and `remove` of a layer change the tree by paths; in other categories they are ordinary keys. A layer is first merged without them by R-CFG-07, then its operations apply to the result in the order `override`, `add`, `remove`, so they see every layer before them and their own layer: a template, the file, a pack patch or a consumer layer. The operation keys never reach the merged tree.

  | Entry | Result |
  | --- | --- |
  | `override: { a.b.c: value }` | replace the value at the path; the path must exist, nothing is created |
  | `add: { a.b: {…} }` | merge the map into the map at the path (R-CFG-07 and R-CFG-14 apply inside it) |
  | `add: { a.b: […] }` | append the list to the list at the path |
  | `add: { a.new: value }` | a last key the map does not have is created; every key before it must exist |
  | `remove: [a.b, a.c.d]` | delete the paths (a single path may be written without the list) |

  A path is keys separated by `.`. A segment names a key of a map; in a list it names the element that is a one-key map with that key (`options: [{ graze: 3 }, { rest: 1 }]`, the segment `graze` goes to `3`) or else the first map element whose `id` is the segment (the segment goes to the element itself). `MergeRules(pathContainers = setOf("regions", "states"))` makes container keys transparent: a segment that a map does not have is looked up in the maps under those keys, in their order, so `activity.idle` finds `regions.activity.states.idle`; `add` creates a new key in the map itself, not in a container. A path that does not exist is `QL-CFG-015` at the path and that operation changes nothing; an operation block of another shape, a path with an empty segment and an `add` whose value and target are not both maps or both lists are `QL-CFG-021`.

## 4. Value types (R-VAL)

`ValueRegistry` contains the built-in types and the consumer's types. Every type: `parse(node): Result<T>`, `format(T): String`, a description for JSON Schema.

| Type | Entry | Example | Kotlin |
| --- | --- | --- | --- |
| Integer, decimal, string, boolean | — | `3`, `0.5`, `"x"`, `true` | `Int`, `Double`, `String`, `Boolean` |
| Duration | `t`, `s`, `m`, `h`, `d` + consumer units | `30s`, `20t`, `1h30m` | `QDuration` (ticks and milliseconds) |
| Milliseconds | `ms`, `t`, `s`, `m`, `h`, `d` | `120ms`, `1.5s`, `1s200ms` | `java.time.Duration` |
| Rate | number / duration | `6/s`, `4/h` | `Rate` |
| Ratio | number / consumer unit | `6/4b` | `Ratio` |
| Range | `from..to` | `0.8s..2.5s`, `3..6` | `QRange<T>` |
| Distribution | functions | `normal(1.0, 0.1)`, `uniform(2, 5)`, `weighted{a: 3, b: 1}` | `Distribution` |
| Chance | a share or a percentage | `0.05`, `5%` | `Chance` |
| Id | `ns:path` or `path` | `minecraft:barrel`, `roseloot:dungeon` | `QId` |
| Tag | `#name` | `#demo:open` | `QTag` |
| Color | `#rrggbb`, `#aarrggbb`, a name from the MiniMessage table | `"#ff9f1a"`, `gold` | `QColor` |
| Time of day | `HH:mm` | `18:00` | `LocalTime` |
| Time window | `HH:mm-HH:mm`, may cross midnight | `"22:00-02:00"` | `TimeWindow` |
| Day of week | `MON…SUN` | `SAT` | `DayOfWeek` |
| Cron | 5 fields: minute, hour, day of month, month, day of week | `"0 18 * * FRI"` | `CronExpr` |
| Curve | a list of points `[x, y]` (R-EXP-09) | `[[0, 1], [0.5, 0.8], [1, 0]]` | `Curve` |
| Formula | a string with `=` at the start (§6) | `"=online > 25 ? 10 : 0"` | `CompiledExpr<T>` |
| Enum | values from the consumer's `enum`, case does not matter | `virtual` | `E` |

A value type is a `ValueType<T>`: `parse(node, sink): T?` reports a bad entry to the `DiagnosticSink`, `format(T)` gives the text from which `parse` returns an equal value (R-VAL-01), and `schema: ValueSchema` describes the text for JSON Schema (R-SCM-04). `ValueRegistry` contains the built-in types and accepts consumer types (`register`); the consumer adds duration units and ratio units (`b` in `6/4b`) through `registerDurationUnit` and `registerRatioUnit`, a taken symbol is an exception at registration (R-VAL-02). `QDuration` stores whole ticks and converts them to milliseconds by `MILLIS_PER_TICK`.

`Distribution` is a hierarchy without a type parameter: `Normal(mean, deviation)` and `Uniform(from, to)` for numbers, `Weighted(weights)` for choosing a label by weight. A color is `#rrggbb`, `#aarrggbb` or one of the 16 MiniMessage names (`black`, `dark_blue` … `white`). Cron, the time window and the curve are registered as the built-in types `cron`, `time-window` and `curve`; a curve is the one built-in type written as a YAML list, so its schema type is `array` and its `format` is a flow list.

- **R-VAL-01.** Every type satisfies the property `parse(format(x)) == x` (a property test for durations, rates, ranges, chances, colors, windows, cron, curves).
- **R-VAL-02.** Duration units are extended by the consumer: `registerDurationUnit("gd", ticks = 24_000)`. A conflict of unit names is a registration error (an exception at startup, not a diagnostic).
- **R-VAL-03.** A range `a..b` with `a > b` is `QL-CFG-023`. A random value from a range is taken only at the moment of use and only through `RandomSource`.
- **R-VAL-04.** `CronExpr.next(after: ZonedDateTime): ZonedDateTime` is deterministic and takes the daylight saving time transition into account (a skipped hour is the nearest next moment, a repeated one is the first). Supported: `*`, lists `a,b`, ranges `a-b`, step `*/n` and `a-b/n`, names `MON…SUN`, `JAN…DEC`. Day of week: `MON=1…SUN=7`, `0` is Sunday too. If both the day of month and the day of week are restricted, either of them matching is enough (as in crontab). A bad expression is `QL-CFG-024`; an expression that never fires in 9 years (for example, `0 0 31 2 *`) is also `QL-CFG-024`, so `next` on a parsed value does not throw.
- **R-VAL-05.** `TimeWindow.contains(LocalTime)` includes the start and excludes the end; a window across midnight (`22:00-02:00`) works.
- **R-VAL-06.** A bad entry of any type is `QL-CFG-021` with the position and an example of the correct entry in the hint.
- **R-VAL-07.** `millis` is a real-time duration in whole milliseconds, for times shorter than a tick (`15ms`, `120ms`). A part of a millisecond is `QL-CFG-021`, not rounded. It is written back in the longest unit other than `t` that divides it (`1500ms` stays `1500ms`, `2000ms` → `2s`). The tick-based `duration` does not change: `120ms` is not a `duration`.

## 5. Schemas and validation (R-SCM)

The consumer describes the keys of a category with a Kotlin DSL:

```kotlin
schema("drops") {
    key("name", text(), required = true)
    key("rows", int(1..6), default = 3)
    key("phases") { key("landed") { key("lock", duration()) } }
    key("on", handlers(events = PluginEvents))
    key("flag", text(), requiresFeature = "worldguard")
    open("params")                       // arbitrary keys
}
```

- **R-SCM-01.** An unknown key is warning `QL-CFG-020` with a hint of the nearest known one (Levenshtein distance ≤ 2).
- **R-SCM-02.** A wrong type is `QL-CFG-021`; a missing required key is `QL-CFG-022` (checked after merging and only for non-abstract files). A key with `default` gets that value before the required keys are checked. A category without a schema is compiled without key checks.
- **R-SCM-03.** Consumer modules can extend the schema of a section (`extend("drops") { … }`) before the content is compiled; a repeated key is a registration error.
- **R-SCM-04.** `JsonSchemaExporter` emits a JSON Schema (draft 2020-12) for every category — for autocompletion in an IDE. A golden test on the schema of the examples. A section takes keys it does not name (no `additionalProperties: false`), since an unknown key is only warning `QL-CFG-020`; a key's default that is a YAML node is written as its value.
- **R-SCM-05.** A key can be marked `requiresFeature("worldguard")`. If the consumer reported that the feature is unavailable (the plugin is missing) — warning `QL-CFG-030 "X is required"`, the rule with this key is turned off, the rest loads. A rule that is off reports nothing else either: a required key under it is not `QL-CFG-022`.
- **R-SCM-06.** `registry.define("loot") { … }` registers a named section; `ref("loot")` uses it in any schema, in another definition and in itself (a provider that holds a provider). Validation follows the file, so a recursive definition ends where the file ends. A `ref` to a name that is never defined is a setup error: `compile` and the JSON Schema export throw before reading a file. The JSON Schema writes a definition once under `$defs/section-<name>`.
- **R-SCM-07.** `exactlyOne("item", "table", "loot")` in a section: after merging and defaults, the section holds exactly one of these keys. None or several is `QL-CFG-025`, at the section or at the second key. The JSON Schema does not express it, because a template may supply the key.
- **R-SCM-08.** `key("flare", defaults = true) { … }` (or `default = SectionDefaults` on a section type): a file without the key gets the section filled with the defaults of its own keys, recursively. It is allowed only on a section declared in place, and only when none of its required keys lacks a default: both are registration errors.

`handlers(events = …)` is checked here for the shape "event → list of actions"; the words themselves are checked when the consumer compiles `on:` with its `ActionRegistry` (R-ACT-05).

## 6. Expressions (R-EXP)

Conditions and formulas are computed by Apache Commons JEXL 3. On top of it — a shorthand.

- **R-EXP-01.** The shorthand is translated to JEXL at compile time:

| Shorthand | JEXL |
| --- | --- |
| `a = b` (a single `=` outside `==`, `!=`, `<=`, `>=`) | `a == b` |
| `&`, `\|` | `&&`, `\|\|` |
| `x in 0.2..0.5` | `(x >= 0.2 && x <= 0.5)` |
| `x between a and b` | `(x >= a && x <= b)` |
| `x in [rest, sleep]` | `x =~ ['rest', 'sleep']` |
| a bare word to the right of a comparison with a string variable (`phase == announced`) | `phase == 'announced'` |
| a duration in an expression (`30s`, `2m`) | a number in the base unit the consumer chose (ticks or ms) |
| `#name` | `tag('name')` |

  The full JEXL syntax is accepted too. An expression that neither the shorthand nor JEXL parses is `QL-EXP-005`. The translation is covered by a golden table "input → JEXL".
- **R-EXP-02.** The consumer registers variables and functions in `ExprScope` with types: `variable("online", Int)`, `function("players_near", args = [Location, Double], returns = Int)`. Dotted names (`drop.tier`, `announce.precise`) are supported as object variables with declared fields. An argument can be limited to a set of names with `ExprScope.allow(function, index, names)`; a value outside it is `QL-EXP-002`. When the vocabulary of an argument is open, `ExprScope.nameArgument(function, index)` accepts a bare name and passes it to the context as text, such as `var(alertness)` or `has_tag(resting)` (a tag is passed without its `#`).
- **R-EXP-03.** Sandbox: its own `JexlPermissions` — only facade objects registered by the consumer and the scope functions are visible. `JexlFeatures` turn off loops, assignments, object creation, lambdas, pragmas, imports, `new`. Test: `''.getClass()`, `new('java.io.File','x')`, `x = 1` (in the full syntax), `for(...)`, `while(...)` → `QL-EXP-010`.
- **R-EXP-04.** Types are checked at compile time against the scope signatures: an unknown name is `QL-EXP-001` with a hint; a wrong number or type of arguments is `QL-EXP-003`; an argument outside the allowed set (the consumer declared an enum) is `QL-EXP-002`. A boolean was expected and the expression gives a number — `QL-EXP-004`.
- **R-EXP-05.** An expression is compiled once into `CompiledExpr<T>`; the string is not parsed at evaluation time. Evaluation is thread-safe: every call gets its own `ExprContext`.
- **R-EXP-06.** An evaluation error (division by zero, null) does not throw an exception to the caller: a condition is `false`, a formula takes the fallback value the caller passes to `evaluate`; a warning in the `DiagnosticSink` no more than once a minute per expression (`QL-EXP-020`).
- **R-EXP-07.** `random()` in expressions comes from the context's `RandomSource`.
- **R-EXP-08.** A list of conditions (`conditions: [a, b]`) is `a && b`; the map `any: [...]` / `all: [...]` / `not: …` holds logical groups. Everything is compiled into one expression. An empty list and an empty `all` are true, an empty `any` is false.
- **R-EXP-09.** A curve is a piecewise linear function: a list of points `[x, y]`, at least two, each exactly two numbers, x strictly growing (no sorting, a repeated x is refused). Between two points the value is linear, before the first and after the last point it is the value of that point. A bad curve is `QL-CFG-021` at the offending node (the list, or the point) with an example in the hint. `Curve.parseNamed(node, sink)` reads a map "name → points" (a `curves.yml` of the consumer): a name is `[a-z_][a-z0-9_]*`, `config-version` is skipped, a bad name (`QL-CFG-021` at the key) or a bad curve is left out and the rest are kept. `ExprScope.curves(curves)` declares `curve(name, x)`, a number: `name` is one of the curve names, another one is `QL-EXP-002` with a hint at compile time (a name that is a keyword is written quoted, `curve('in', x)`); `x` is a number. The library computes the value itself inside the sandbox, the `ExprContext` is not asked. Merging curves from several sources is the consumer's business.

```yaml
lay_by_hunger: [[0.0, 1.0], [0.5, 0.8], [1.0, 0.0]]   # curve(lay_by_hunger, need) * 2
```

## 7. Action strings and `on:` blocks (R-ACT)

```text
action := mechanic ['{' args '}'] [SP '@' targeter ['{' args '}']] [SP '?' condition] [SP '~' delay]
args   := arg (',' SP? arg)*        arg := key '=' value
value  := number | duration | word | '"…"' | "'…'" | '[' list ']'
```

```text
broadcast{msg=demo.announce} @all ?!announce.precise
sound{s=entity.generic.explode, volume=2} @here
command{cmd="rg remove demo_{drop.id}"} ~2s
```

- **R-ACT-01.** The consumer registers mechanics, targeters and events in `ActionRegistry`: `MechanicDef(name, args = schema, targeters = …)`, `TargeterDef(name, args)`, `EventDef(name, args, provides = [variables])`. `args` is the name and the value type of every argument; `targeters` is the set a mechanic accepts, and an empty set accepts every registered one. A name is registered once; a repeated one is an error at registration, not a diagnostic. The name `delay` is reserved for the `delay{…}` line of R-ACT-08 and cannot be registered as a mechanic (`IllegalArgumentException`).
- **R-ACT-02.** The long form is a map: `- mechanic: sound`, arguments as keys, `target:`, `if:`, `delay:`. The short and the long form are compiled into one `CompiledAction`. A missing argument is not an error: whether an argument is required is the mechanic's own business. A delay (`~2s`, `delay{1s}`, `delay:`) is a `duration` in the consumer's units or, for a time shorter than a tick, a `millis` value (`~120ms`, R-VAL-07); `CompiledAction.delay` and `ActionHost.schedule` take a `java.time.Duration`, and a host that counts in ticks rounds it up.
- **R-ACT-03.** Flow: `- sequence: [ … ]` (in order, with `delay{…}` inside), `- random: [ … ]` (a list of choices, each `{ weight: 3, do: [ … ] }` or one action of weight 1; an empty list is `QL-ACT-001`), `- chance: 30%` + `do:`, `- repeat: {times, every}` + `do:` (the map takes only `times` and `every`, any other key is `QL-ACT-001`; or `repeat: 3` with `every:` beside it; a turn is unrolled at load, at most a hundred of them; nested repeats multiply, so the actions of one list, with every repeat unrolled, are at most 10 000, and a list past that is `QL-ACT-001` and nothing more of it is built), `- if: …` + `then:` / `else:`. A flow takes `if:` and `delay:` of its own.
- **R-ACT-04.** Actions are written as **block** lists. An action string inside flow notation (`[ … ]`, `{ … }`) without quotes breaks YAML — the hint in `QL-CFG-001` points to this. An action string that contains "colon + space" (`cmd="say Cargo: {area}"`) is put into single quotes entirely: `- 'command{cmd="say Cargo: {area}"}'`. `${…}` as a value inside a flow map is also quoted: `{ lock: "${lock}" }`.
- **R-ACT-05.** The `on:` block is a map "event → list of actions". An event with arguments is written `countdown{at=30s}` or `player_enter{r=16}`. An unknown event, mechanic or targeter is `QL-ACT-011` with a hint; a bad argument is `QL-ACT-012`. A handler written `~` is a deleted one (R-CFG-07) and is not compiled at all. An event with one bad action (any error in its list) is left out as a whole, its good actions included. Handlers are selected by the event name only: an `on:` block may hold several handlers of one event with different arguments (`tick{every=1s}` and `tick{every=60s}`). `HandlerSet.of(name)` returns all of them in the order of the file, `ActionRuntime.run(plan, ctx, host)` runs all of them, and a consumer that needs one of them picks it by `Handler.event.args` and runs that handler's `actions` itself. An event written outside an `on:` block (for example the part before ` -> target` of a consumer's `on: sense{r=10} -> alert`) is compiled alone by `ActionCompiler.event(text, at, sink)` into a `CompiledCall` (name, checked arguments, position) with the same diagnostics, and text after the event is `QL-ACT-001`. `ActionCompiler.actions(node, event, sink)` and `ActionCompiler.condition(node, event, sink)` compile an action list and a condition in the scope of that event (R-ACT-06), as its handler in an `on:` block would; an event that is not registered there is an exception, not a diagnostic.
- **R-ACT-06.** The condition `?…` and the argument values see the variables the event declared (`provides`), plus the consumer's common scope. A reference to a variable the event does not provide is `QL-ACT-013` and not `QL-EXP-001`: inside an action string the event decides the vocabulary.
- **R-ACT-07.** Substitutions `{name}` in string arguments are scope and event variables; they are resolved at execution time. An unknown substitution is `QL-ACT-014` at compile time. A name is `{` a variable name `}` without spaces; `${…}` is a template parameter of R-CFG-05 and never a substitution. A name the host has no value for at execution stays as written.
- **R-ACT-08.** Execution: `ActionRuntime.run(plan, ctx, host)` calls `ActionHost.execute(mechanic, args, targets)`, `ActionHost.resolve(targeter, args, ctx)`, `ActionHost.schedule(delay, task)`. Delays and execution threads are the host's concern. An empty targeter result means the action is skipped without an error; an action without a targeter is given an empty target list and applies to the subject of the event, which the host knows itself.
- **R-ACT-09.** An exception in a mechanic does not interrupt the remaining actions of the list; the host gets `QL-ACT-020` with the mechanic name and the position in the YAML.
- **R-ACT-10.** Merging of `on:` follows R-CFG-07: `land+:` adds actions to the inherited ones, `land:` replaces.

## 8. Compilation, snapshots, reload, migrations

- **R-CFG-10.** `ContentCompiler.compile(source): CompileResult(snapshot, diagnostics)`. Compilation is atomic: on any error-level error the consumer keeps the old snapshot; the errors are returned in full.
- **R-CFG-11.** Errors of one file do not prevent checking the others: all diagnostics are collected in one pass.
- **R-CFG-16.** A consumer passes its own `checks` to `ContentCompiler`: they get the whole compiled snapshot and the sink once, after the library reported no error, and before the result is returned. An error they report makes the snapshot null, as one of the library's does (R-CFG-10). A consumer reports its own codes through the `Code` interface that `DiagnosticCode` implements; a consumer code must not start with `QL-`.
- **R-CFG-12.** `config-version` in every top-level file. `ConfigMigration(from, to, transform)` is a chain; before writing, a copy is put into `.backup/<yyyy-MM-dd_HH-mm>/`; comments are preserved (rewriting through nodes with positions, not by serializing the tree anew).
- **R-CFG-13.** Strings for players are a language file key or a literal. Quill knows nothing about MiniMessage: texts are strings, the formatting is done by the consumer.

## 9. Diagnostic codes

| Code | Level | Meaning |
| --- | --- | --- |
| `QL-CFG-001` | error | YAML does not parse (with a hint about flow notation if it looks like R-ACT-04), or a file or folder cannot be read (the folder is skipped) |
| `QL-CFG-002` | error | `id` does not match the file path or is not text |
| `QL-CFG-003` | error | two files of one category have the same id: the later one (root first, then packs by priority) is left out |
| `QL-CFG-010` | error | `extends` cycle |
| `QL-CFG-011` | error | unknown `${param}` |
| `QL-CFG-012` | error | a template from `extends` is not found |
| `QL-CFG-013` | warning | a merge suffix on a key that the parent does not have |
| `QL-CFG-014` | warning | a parameter that only a descendant declares is never used (probably a typo) |
| `QL-CFG-015` | error | a path operation (`override`, `add`, `remove`) names a path that does not exist |
| `QL-CFG-020` | warning | unknown key (with a hint) |
| `QL-CFG-021` | error | wrong type or entry of a value |
| `QL-CFG-022` | error | required key is missing |
| `QL-CFG-023` | error | a range whose start is greater than the end |
| `QL-CFG-024` | error | bad cron expression |
| `QL-CFG-025` | error | a section holds none or several of the keys of which it takes exactly one (R-SCM-07) |
| `QL-CFG-030` | warning | a key requires an unavailable feature (the plugin is missing) |
| `QL-CFG-040` | error | pack not loaded: a requirement of `requires` (a pack or a dependency, or its version) is not satisfied |
| `QL-CFG-041` | error | `pack.yml` is bad (including a malformed version range), its id has characters outside `a-z`, `0-9`, `_`, `.`, `-`, or its id is already used by an earlier pack: the pack is not loaded |
| `QL-CFG-042` | error | pack patch matches no file: its target is not a file of the content, so it was never applied |
| `QL-CFG-050` | error | config migration failed (the file is not changed) |
| `QL-EXP-001` | error | unknown function or variable |
| `QL-EXP-002` | error | an argument outside the allowed set |
| `QL-EXP-003` | error | wrong number or type of arguments |
| `QL-EXP-004` | error | the result type is wrong (a boolean was expected) |
| `QL-EXP-005` | error | the expression does not parse |
| `QL-EXP-010` | error | forbidden construct (sandbox) |
| `QL-EXP-020` | warning | evaluation error (logged no more than once a minute) |
| `QL-ACT-001` | error | the action string does not parse |
| `QL-ACT-011` | error | unknown event, mechanic or targeter |
| `QL-ACT-012` | error | bad argument of a mechanic, targeter or event |
| `QL-ACT-013` | error | the variable is not available in this event |
| `QL-ACT-014` | error | unknown substitution `{…}` |
| `QL-ACT-020` | warning | a mechanic threw an exception at execution |

`Diagnostic(severity, code, message, pos, hint)`; `message` and `hint` are in English, the consumer can translate by code. A new code goes into this table in the same PR. A consumer's own codes (any `Code` whose id does not start with `QL-`) are not in this table.

The library does not format diagnostics: neither ANSI nor MiniMessage. `Diagnostic` is data, the output is the consumer's business.

## 10. Library whitelist and build

| Library | Module | How |
| --- | --- | --- |
| Kotlin stdlib | all | `api` |
| snakeyaml-engine | `quill-core` | `implementation`; the consumer relocates the package in its shadow |
| Apache Commons JEXL 3 | `quill-expr` | `implementation`; the consumer relocates |
| Tests: JUnit 5, Kotest (assertions, property), Konsist, JMH | test | — |
| Build: Kotlin Gradle plugin, Kover, detekt, ktlint-gradle, binary-compatibility-validator, `maven-publish`, `me.champeau.jmh` | build | — |

- Group `io.github.mrroxandi.quill` (Maven Central and GitHub Packages; the Kotlin packages stay `dev.roxandi.quill.*`), artifacts `quill-core`, `quill-expr`, `quill-actions`, `quill-testkit`. The version is SemVer; before 1.0 a minor version may break the API with an entry in `CHANGELOG.md`.
- `explicitApi()`, `allWarningsAsErrors`, toolchain 21, `-Xjsr305=strict`.
- Publishing: `publishToMavenLocal` always; a `v*` tag publishes signed artifacts to Maven Central through the Central Portal and to GitHub Packages (`https://maven.pkg.github.com/MrRoxandi/Quill`).
