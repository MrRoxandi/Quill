# Changelog

All notable changes to Quill are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[semantic versioning](https://semver.org/spec/v2.0.0.html). Before 1.0 a minor version may break
the API, and every such change is listed here.

## [Unreleased]

### Added

- Repository scaffolding: six Gradle modules, build-logic with the `quill.kotlin`, `quill.test`,
  `quill.publish` and `quill.coverage` convention plugins, detekt and ktlint.
- `LICENSE` (GPL-3.0-or-later), README, changelog, editor configuration and the contribution
  rules of the repository.
- Coverage thresholds per module in `gradle/coverage-thresholds.toml`, read by the build; the
  `checkCoverageConfig` task fails when a module has no tests.
- Architecture tests for the rules of `docs/TESTING.md` §5: no platform imports, module layers,
  third-party APIs kept at home, clocks and randomness, KDoc on public types, stateless singletons,
  and diagnostic codes known to `docs/SPEC.md` §9.
- GitHub Actions: lint, tests, architecture tests, coverage with a pull-request comment, build,
  and a check that the four published artifacts reach the local Maven repository.
