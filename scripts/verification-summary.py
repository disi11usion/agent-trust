"""Summarize paired PostgreSQL reconstruction samples from IncrementalCostTest."""
from collections import defaultdict
from pathlib import Path
from statistics import median
import sys

groups = defaultdict(list)
for line in Path(sys.argv[1]).read_text().splitlines():
    if line.startswith("VERIFY25 "):
        row = dict(item.split("=") for item in line.split()[1:])
        key = int(row.pop("nodes")), int(row.pop("append"))
        groups[key].append({field: int(value) for field, value in row.items()})

if groups.keys() != {(n, d) for n in (20, 80, 320) for d in (0, 3)}:
    raise SystemExit("Incomplete VERIFY-25 matrix")
for (size, delta), rows in sorted(groups.items()):
    if len(rows) != 5:
        raise SystemExit("Expected five measured rounds")
    times = {k: median(r[k] for r in rows) / 1000 for k in rows[0]}
    ratio = times["fullTotalUs"] / times["fastTotalUs"]
    print(size, delta, *(f"{v:.3f}" for v in times.values()), f"{ratio:.2f}x")
