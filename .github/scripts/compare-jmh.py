#!/usr/bin/env python3
"""Compare JMH results with the baseline.

Usage: compare-jmh.py BASELINE RESULTS

BASELINE is a JSON object: benchmark name -> {"score": number, "unit": string}.
RESULTS is the JSON file written by the JMH plugin (resultFormat JSON).

Prints a markdown table and exits with 1 when a benchmark is more than 20 % slower than its
baseline, or when a baseline benchmark is missing from the results.
"""

import json
import sys

MAX_SLOWDOWN = 1.20

# Time units in nanoseconds per unit; a baseline and a result in different time units are converted.
TIME_UNITS = {"ns/op": 1.0, "us/op": 1e3, "ms/op": 1e6, "s/op": 1e9}


def to_common(score, unit, other_unit):
    """Return (score converted to the unit of other_unit, same_dimension)."""
    if unit == other_unit:
        return score, True
    if unit in TIME_UNITS and other_unit in TIME_UNITS:
        return score * TIME_UNITS[unit] / TIME_UNITS[other_unit], True
    return score, False


def slowdown(mode, baseline, current):
    """How many times slower the current score is; above 1 is worse."""
    # avgt: time per operation, higher is worse. thrpt: operations per time, lower is worse.
    if mode == "thrpt":
        return baseline / current if current else float("inf")
    return current / baseline if baseline else float("inf")


def load_results(path):
    with open(path, encoding="utf-8") as handle:
        entries = json.load(handle)
    results = {}
    for entry in entries:
        metric = entry["primaryMetric"]
        results[entry["benchmark"]] = {
            "mode": entry["mode"],
            "score": float(metric["score"]),
            "unit": metric["scoreUnit"],
        }
    return results


def compare(baseline, results):
    rows = []
    failed = False
    for name in sorted(baseline):
        expected = baseline[name]
        result = results.get(name)
        if result is None:
            rows.append((name, expected, None, "missing", "FAIL"))
            failed = True
            continue
        score, same = to_common(result["score"], result["unit"], expected["unit"])
        if not same:
            rows.append((name, expected, result, "unit mismatch", "FAIL"))
            failed = True
            continue
        ratio = slowdown(result["mode"], expected["score"], score)
        change = f"{(ratio - 1) * 100:+.1f} %"
        status = "FAIL" if ratio > MAX_SLOWDOWN else "ok"
        failed = failed or status == "FAIL"
        rows.append((name, expected, result, change, status))
    for name in sorted(set(results) - set(baseline)):
        rows.append((name, None, results[name], "not in baseline", "new"))
    return rows, failed


def cell(entry):
    if entry is None:
        return "-"
    return f"{entry['score']:.4g} {entry['unit']}"


def markdown(rows):
    lines = [
        "### JMH benchmarks",
        "",
        "| Benchmark | Baseline | Current | Change | Status |",
        "| --- | --- | --- | --- | --- |",
    ]
    for name, expected, result, change, status in rows:
        lines.append(f"| {name} | {cell(expected)} | {cell(result)} | {change} | {status} |")
    lines.append("")
    lines.append(f"A benchmark more than +{(MAX_SLOWDOWN - 1) * 100:.0f} % slower than its baseline fails the check.")
    return "\n".join(lines)


def main(argv):
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    with open(argv[1], encoding="utf-8") as handle:
        baseline = json.load(handle)
    rows, failed = compare(baseline, load_results(argv[2]))
    print(markdown(rows))
    if failed:
        print("\nSome benchmarks are more than 20 % slower than the baseline.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
