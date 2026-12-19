"""Summarize complete PERF-22 samples in microseconds, using nearest-rank p95."""
from collections import defaultdict
from math import ceil
from statistics import median
from pathlib import Path
import sys

groups = defaultdict(list)
for line in Path(sys.argv[1]).read_text().splitlines():
    if not line.startswith(("PERF22 ", "LOCK22 ")):
        continue
    tag, *values = line.split()
    fields = dict(pair.split("=") for pair in values)
    keys = ("prefix", "hops", "full") if tag == "PERF22" else ("clients",)
    key = tuple(int(fields.pop(k)) for k in keys)
    sample = {name: int(value) for name, value in fields.items()}
    if tag == "PERF22":
        sample["sql"] = sample["events"] + sample["edges"]
    groups[key].append(sample)

expected = {(20, 0, 20), (80, 1, 80), (80, 5, 80), (80, 20, 80), (320, 5, 320),
            (20, 0, 80), (20, 0, 320), (1,), (8,), (16,)}
if groups.keys() != expected:
    raise SystemExit("Incomplete PERF-22 matrix")
for key, samples in sorted(groups.items()):
    if len(samples) != (5 if len(key) == 3 else key[0] * 5):
        raise SystemExit(f"Unexpected sample count for {key}")
    values = []
    for name in samples[0]:
        series = sorted(s[name] for s in samples)
        values.append(f"{name}={median(series):g}")
        if name == "acquire":
            values.append(f"p95={series[ceil(.95 * len(series)) - 1]}")
    print(key, len(samples), *values)
