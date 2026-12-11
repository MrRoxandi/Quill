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

The threshold can be raised in any PR, lowered only with the maintainer's approval.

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

## 5. Architecture tests (source scanner)

`quill-architecture-tests` reads the sources with its own regex scanner (`Rules.kt`); no architecture library is used. Most rules see the code with comments and string contents removed; rule 6 (KDoc) and rule 8 (diagnostic codes, which are string literals) read the raw text.

1. `org.bukkit.*`, `io.papermc.*`, `net.kyori.*`, `net.minecraft.*`, `com.mojang.*` appear nowhere.
2. `quill-core` does not import `quill-expr` and `quill-actions`; `quill-expr` does not import `quill-actions`.
3. `org.apache.commons.jexl3` only in `quill-expr`; `org.snakeyaml.engine` only in `quill-core`.
4. Time and randomness only in the `Clock` and `RandomSource` implementations.
5. Public classes have KDoc.
6. No mutable global `object`s.
7. Every `QL-…` code mentioned in the code is in `docs/SPEC.md` §9 (the test reads the file). The reverse check — that every code of the table is used in the code — is not automated yet.
8. No tracked file under `docs/` contains a NUL byte.

## 6. Benchmarks

| Benchmark                                                 | Target   |
| --------------------------------------------------------- | -------- |
| Evaluating a simple condition (`online >= 10 && tps >= 18`) | < 1 µs   |
| Compiling 200 example files with merging                  | < 300 ms |
| Parsing 1000 action strings                               | < 50 ms  |
| `CronExpr.next`                                           | < 5 µs   |

The benchmarks live in `quill-benchmarks/src/jmh/kotlin`, one class per target. `./gradlew :quill-benchmarks:jmh`
writes the results to `quill-benchmarks/build/results/jmh/results.json`.

The baseline is `quill-benchmarks/baseline.json`: a JSON object from the benchmark name (`dev.roxandi…`, as JMH names it)
to `{"score": …, "unit": …}`. The nightly run compares every result with it and fails when a benchmark is more than
20 % slower; `.github/scripts/compare-jmh.py` does the comparison and prints the table.

To refresh the baseline, for instance after an intended change of the cost:

1. Take the `jmh-results` artifact of a green `nightly` run (the same runner type every night), or run
   `./gradlew :quill-benchmarks:jmh` on a quiet machine.
2. Copy the `score` and `scoreUnit` of each benchmark into `quill-benchmarks/baseline.json`.
3. Commit it with the reason in the message. A baseline is lowered or raised only with the maintainer's approval.

## 7. CI

1. `./gradlew build` (detekt, ktlint, tests, `koverVerify`, architecture tests, `apiCheck`).
2. Kover XML → a comment in the PR.
3. Nightly (`.github/workflows/nightly.yml`, 03:00 UTC and on demand): `./gradlew :quill-benchmarks:jmh`, then
   `compare-jmh.py` against `quill-benchmarks/baseline.json`. The table goes to the job summary, a regression of more
   than 20 % fails the job, and `results.json` is uploaded as the `jmh-results` artifact.
