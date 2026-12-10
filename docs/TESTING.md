# Quill tests and coverage

Several plugins use the library, so the threshold is high everywhere: an error in merging or in the sandbox breaks every consumer at once.

## 1. Tools

| What         | Library                          |
| ------------ | -------------------------------- |
| Framework    | JUnit 5, tags `@Tag("R-…")`      |
| Checks       | Kotest assertions                |
| Properties   | deterministic loops over fixed values (`SeededRandom`) |
| Architecture | source scanning (`quill-architecture-tests`) |
| Coverage     | Kover, `koverVerify` per module  |
| Benchmarks   | JMH (`me.champeau.jmh`)          |
| API          | binary-compatibility-validator   |
| Golden       | `GoldenFile` from `quill-testkit` |

MockK is not needed: the library has no third-party APIs.

## 2. Thresholds (line / branch, %)

| Module                                         | Threshold                                                    |
| ---------------------------------------------- | ------------------------------------------------------------ |
| `quill-core`                                   | **95 / 90**                                                  |
| `quill-expr`                                   | **95 / 90**                                                  |
| `quill-actions`                                | **95 / 90**                                                  |
| `quill-testkit`                                | 80 / 70 (it is tested because consumers use it)              |
| `quill-architecture-tests`, `quill-benchmarks` | excluded                                                     |

```toml
[default]
line = 95
branch = 90

[modules."quill-testkit"]
line = 80
branch = 70

[excluded]
modules = ["quill-architecture-tests", "quill-benchmarks"]
```

The threshold can be raised in any PR, lowered only with a human's approval.

## 3. Test levels

| Level       | Rules                                                                                                              |
| ----------- | ------------------------------------------------------------------------------------------------------------------ |
| Unit        | No real time and randomness. Name: `` `condition — result` ``. Rule → `@Tag`                                        |
| Properties  | round-trip parsing of values (R-VAL-01), associativity of merging independent keys, determinism of `RandomSource.fork` |
| Golden      | the resulting trees of the examples after merging (JSON), shorthand translation to JEXL, JSON Schema, parsing of action strings |
| Threads     | expressions and `ActionRuntime` from several threads with different contexts                                       |
| Diagnostics | every code of `SPEC.md` §9 has at least one test with an exact position (file, line, column)                        |

## 4. How coverage is counted

```bash
./gradlew koverVerify
./gradlew koverHtmlReport
```

`checkCoverageConfig` fails if a module from `settings.gradle.kts` has no tests and is not excluded.

## 5. Architecture tests (Konsist)

1. `org.bukkit.*`, `io.papermc.*`, `net.kyori.*`, `net.minecraft.*`, `com.mojang.*` appear nowhere.
2. `quill-core` does not import `quill-expr` and `quill-actions`; `quill-expr` does not import `quill-actions`.
3. `org.apache.commons.jexl3` only in `quill-expr`; `org.snakeyaml.engine` only in `quill-core`.
4. Time and randomness only in the `Clock` and `RandomSource` implementations.
5. Public classes have KDoc.
6. No mutable global `object`s.
7. Every `QL-…` code mentioned in the code is in `docs/SPEC.md` §9 (the test reads the file); the reverse check — that every code of the table is used in the code — is turned on together with the first diagnostics in L-04.

## 6. Benchmarks (the baseline is filled in L-10)

| Benchmark                                                 | Target   |
| --------------------------------------------------------- | -------- |
| Evaluating a simple condition (`online >= 10 && tps >= 18`) | < 1 µs   |
| Compiling 200 example files with merging                  | < 300 ms |
| Parsing 1000 action strings                               | < 50 ms  |
| `CronExpr.next`                                           | < 5 µs   |

The nightly run fails on a regression of more than 20 % from the baseline.

## 7. CI

1. `./gradlew build` (detekt, ktlint, tests, `koverVerify`, architecture tests, `apiCheck` after L-10).
2. Kover XML → a comment in the PR.
3. At night: JMH and a comparison with the baseline.
