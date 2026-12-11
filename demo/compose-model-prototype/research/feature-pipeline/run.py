"""Time the features pipeline in independent, sequential JVM and Chrome/Wasm workers."""

import argparse
import datetime
import json
import math
import os
from pathlib import Path
import platform
import statistics
import subprocess
import tempfile
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[4]
MODULE = ROOT / "maps-kt-features"
TASKS = {"jvm": "jvmTest", "wasm": "wasmJsBrowserTest"}
CASES = ["ReplaceUnchanged", "ReplaceOneMarker", "ReplaceAll", "Frame", "FrameWithPicker"]
SIZES = [100, 1000, 10000]


def cpu():
    if os.name == "nt":
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as key:
            return winreg.QueryValueEx(key, "ProcessorNameString")[0].strip()
    return platform.processor() or platform.machine()


def read_rows(lines):
    rows = []
    for line in lines:
        _, marker, payload = line.partition("FEATURE_PROBE ")
        if marker and payload.startswith("{"):
            row, _ = json.JSONDecoder().raw_decode(payload)
            rows.append(row)
    return rows


def run_worker(target, seed, directory):
    task = TASKS[target]
    log = directory / f"{target}-{seed}.log"
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper), "--offline", "--console=plain", "--max-workers=2",
               ":maps-kt-features:" + task, "--rerun", "--tests", "*FeaturePipelineBenchmark*"]
    env = dict(os.environ, MAPS_FEATURE_BENCHMARK="1", MAPS_FEATURE_SEED=str(seed))
    with log.open("wb") as stream:
        result = subprocess.run(command, cwd=ROOT, env=env, stdout=stream, stderr=subprocess.STDOUT)
    if result.returncode:
        raise RuntimeError(f"Gradle returned {result.returncode}; see {log}")
    files = list((MODULE / "build" / "test-results" / task).glob("TEST-*FeaturePipelineBenchmark*.xml"))
    if len(files) != 1:
        raise RuntimeError(f"Expected one benchmark XML in {task}, got {files}")
    suite = ET.parse(files[0]).getroot()
    if (suite.get("tests"), suite.get("failures"), suite.get("errors"), suite.get("skipped")) != ("1", "0", "0", "0"):
        raise RuntimeError(f"Incomplete benchmark test: {suite.attrib}")
    rows = read_rows((suite.findtext("system-out") or "").splitlines())
    if not rows:
        rows = read_rows(log.read_text(encoding="utf-8", errors="replace").splitlines())
    keys = {(r["features"], r["case"]) for r in rows}
    if len(rows) != len(SIZES) * len(CASES) or keys != {(n, c) for n in SIZES for c in CASES}:
        raise RuntimeError(f"Incomplete benchmark matrix ({len(rows)} rows); see {log}")
    for r in rows:
        if (r["platform"] != target or r["seed"] != seed or len(r["single_ns"]) != 100
                or len(r["batch_ns"]) != 32 or min(r["single_ns"]) < 0 or min(r["batch_ns"]) < 0):
            raise RuntimeError(f"Invalid measurement in {log}")
    return rows


def p95(values):
    return sorted(values)[math.ceil(0.95 * len(values)) - 1]


def summarize(rows):
    summary = []
    for target in TASKS:
        for n in SIZES:
            for case in CASES:
                group = [r for r in rows if (r["platform"], r["features"], r["case"]) == (target, n, case)]
                means = [statistics.mean(r["batch_ns"]) / r["batch_size"] / 1e6 for r in group]
                tails = [p95(r["single_ns"]) / 1e6 for r in group]
                alloc = [r["batch_allocated_bytes"] / (32 * r["batch_size"]) for r in group
                         if r["batch_allocated_bytes"] is not None]
                summary.append(dict(platform=target, features=n, case=case,
                                    mean_ms=round(statistics.median(means), 5),
                                    p95_ms=round(statistics.median(tails), 5),
                                    p95_range_ms=[round(min(tails), 5), round(max(tails), 5)],
                                    bytes_per_op=round(statistics.median(alloc)) if alloc else None))
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new JSON report (never overwritten)")
    parser.add_argument("--runs", type=int, default=3, help="independent workers per target")
    args = parser.parse_args()
    if args.runs < 1 or args.output.exists():
        parser.error("supply a new output file and at least one run")
    build = MODULE / "build"
    build.mkdir(exist_ok=True)
    directory = Path(tempfile.mkdtemp(prefix="feature-probe-", dir=build))
    print(f"Worker logs: {directory}", flush=True)
    rows = []
    for seed in range(1, args.runs + 1):
        for target in (list(TASKS) if seed % 2 else list(reversed(TASKS))):
            print(f"Starting {target} worker {seed}", flush=True)
            batch = run_worker(target, seed, directory)
            (directory / f"{target}-{seed}.json").write_text(json.dumps(batch), encoding="utf-8")
            rows.extend(batch)
    report = dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
                  checkout=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                  os=platform.platform(), cpu=cpu(), logical_cpus=os.cpu_count(), workers_per_target=args.runs,
                  workload="One bound group, 90% circles, 10% eight-vertex routes, seven z levels. Stable part keys.",
                  scope="Replace: prepared lists, no subscribers, one-marker change at index N/2+1. Frame: existing store, Web Mercator at zoom 14, 960x640 logical pixels, density 1, seven z levels, draw commands consumed by a coordinate checksum; no raster, layout, presentation, or replace. Wasm is the Gradle development test executable in headless Chrome, not a release build.",
                  statistics="Per worker: >=64 calls and >=250 ms warmup per cell, 100 single calls, 32 batches. Median of worker batched mean costs and median of nearest-rank single-call p95s; range is across workers. JVM allocated bytes on calling thread during batches, not retained heap. No Wasm allocation counter.",
                  summary=summarize(rows), raw=rows)
    args.output.parent.mkdir(exist_ok=True, parents=True)
    with args.output.open("x", encoding="utf-8", newline="\n") as out:
        # One row per line keeps the raw samples compact and directly diffable.
        head = {k: v for k, v in report.items() if k not in ("summary", "raw")}
        out.write(json.dumps(head, indent=2)[:-2])
        for key in ("summary", "raw"):
            out.write(f',\n  "{key}": [\n    ')
            out.write(",\n    ".join(json.dumps(row, separators=(",", ":")) for row in report[key]))
            out.write("\n  ]")
        out.write("\n}\n")
    print(f"Saved {len(rows)} cells to {args.output}")


if __name__ == "__main__":
    main()
