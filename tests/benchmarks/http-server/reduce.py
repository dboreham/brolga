#!/usr/bin/env python3
"""Turns the runs of ramp.py into the numbers the charts use.

usage: reduce.py RUNS OUT.json NAME...

Gives percentiles for each step and for every five seconds, by the moment a request was due, and
memory for every second. NAME is one-RUNTIME or four-RUNTIME for the charts.
"""
import json
import math
import pathlib
import sys

SLICE = 5
MARKS = [.5, .9, .99, .999]


def marks(times):
    times = sorted(times)
    return [times[min(len(times) - 1, int(q * len(times)))] / 1000 for q in MARKS] if times else []


def reduced(runs, name):
    info = json.loads((runs / f"{name}.txt").read_text())
    step, rates = info["seconds"], [int(r) for r in info["rates"].split(",")]
    raw = memoryview((runs / f"{name}.load").read_bytes())
    due, times = raw.cast("Q")[::2], raw.cast("I")[2::4]
    slices = [[] for _ in range(math.ceil(step * len(rates) / SLICE))]
    steps = [[] for _ in rates]
    for d, t in zip(due, times):
        slices[int(d / 1e6 / SLICE)].append(t)
        steps[int(d / 1e6 / step)].append(t)
    memory = [tuple(map(float, line.split())) for line in (runs / f"{name}.mem").read_text().splitlines()]
    rows = []
    for i, (rate, answered) in enumerate(zip(rates, steps)):
        within = [m for m in memory if i * step <= m[0] < (i + 1) * step]
        first, last = within[0], within[-1]
        rows.append({"rate": rate, "answered": len(answered), "due": round(rate * step), "ms": marks(answered),
                     "peak_mib": max(m[1] for m in within) / 1024,
                     "cpu_percent": (last[2] - first[2]) / (last[0] - first[0])})

    # A slice that the server never finished has no true percentiles, so it stays empty.
    def whole(i):
        return len(slices[i]) >= 0.95 * SLICE * rates[int(i * SLICE / step)]

    return {"runtime": info["runtime"], "cpus": info["cpus"], "step_s": step, "slice_s": SLICE,
            "load": info["load"].strip(), "steps": rows,
            "slices": [[round(x, 3) for x in marks(s)] if whole(i) else None for i, s in enumerate(slices)],
            "memory_mib": [[round(m[0], 1), round(m[1] / 1024, 1)] for m in memory]}


if __name__ == "__main__":
    folder, target = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    target.write_text(json.dumps({name: reduced(folder, name) for name in sys.argv[3:]}) + "\n")
