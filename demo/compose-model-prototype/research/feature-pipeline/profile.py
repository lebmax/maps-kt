"""Collect named Wasm frame CPU profiles or regenerate the summary from the raw archive."""

import argparse
from collections import Counter
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import platform
import statistics
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

from run import MODULE, ROOT, SIZES, cpu, p95


def collect(directory, runs):
    directory.mkdir(parents=True, exist_ok=False)
    build = MODULE / "build"
    build.mkdir(exist_ok=True)
    scratch = Path(tempfile.mkdtemp(prefix="frame-profile-", dir=build))
    print("Worker files:", scratch, flush=True)
    manifest = dict(checkout=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                    utc=datetime.now(timezone.utc).isoformat(), cpu=cpu(), os=platform.platform(), interval_us=1000,
                    platform="Gradle Wasm development test executable, ChromeHeadless", workers=[])
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    for seed in range(1, runs + 1):
        worker = scratch / str(seed)
        worker.mkdir()
        env = dict(os.environ, MAPS_FEATURE_BENCHMARK="1", MAPS_FEATURE_SEED=str(seed),
                   MAPS_FRAME_PROFILE_DIR=str(worker))
        log = worker / "gradle.log"
        print(f"Starting worker {seed}/{runs}", flush=True)
        with log.open("wb") as stream:
            result = subprocess.run([str(wrapper), "--offline", "--console=plain", "--max-workers=2",
                                     ":maps-kt-features:wasmJsBrowserTest", "--rerun", "--tests",
                                     "*WasmFrameCpuProfile*"], cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT, env=env)
        if result.returncode:
            raise RuntimeError(f"Worker failed: {log}")
        folder = MODULE / "build/test-results/wasmJsBrowserTest"
        xml, = folder.glob("TEST-*WasmFrameCpuProfile*.xml")
        suite = ET.parse(xml).getroot()
        if [suite.get(k) for k in ("tests", "errors", "failures", "skipped")] != ["1", "0", "0", "0"]:
            raise RuntimeError(f"Unexpected suite: {suite.attrib}")
        rows = [json.loads(line.split("FRAME_CPU ", 1)[1]) for line in
                (suite.findtext("system-out") or "").splitlines() if "FRAME_CPU " in line]
        if len(rows) != 12 or {(r["features"], r["block"]) for r in rows} != {(n, b) for n in SIZES for b in range(4)}:
            raise RuntimeError(f"Incomplete timing matrix: {xml}")
        for r in rows:
            if (r["seed"] != seed or len(r["baseline_ns"]) < 8 or len(r["baseline_ns"]) != len(r["profiled_ns"])
                    or min(r["baseline_ns"] + r["profiled_ns"]) <= 0):
                raise RuntimeError("Invalid pair")
        expected = {f"frame-{n}-{b}.cpuprofile" for n in SIZES for b in range(4)}
        if {p.name for p in worker.glob("*.cpuprofile")} != expected:
            raise RuntimeError(f"Incomplete CDP collection: {worker}")
        manifest["workers"].append(dict(seed=seed, browser=json.loads((worker / "cdp.json").read_text()), rows=rows))

    raw = directory / "raw.zip"
    with zipfile.ZipFile(raw, "x", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", json.dumps(manifest, separators=(",", ":")))
        for p in sorted(scratch.glob("*/*.cpuprofile")):
            z.write(p, p.relative_to(scratch).as_posix())
    return raw


def classify(stack):
    # Attribute reads inside comparison or projection are charged to the enclosing operation.
    if stack[0] == "(garbage collector)":
        return "gc"
    if not any("FramePreparationProbe.runFrame" in f or "features.drawFeatureFrame" in f for f in stack):
        return "outside"
    if any("sort" in f.lower() and "kotlin." in f for f in stack):
        return "ordering"
    if any("DrawScope.toOffset" in f or "CanvasState.toOffset" in f or
           "MapCanvasState.toDpOffset" in f or "WebMercatorProjection." in f for f in stack):
        return "projection"
    if any("kscience.attributes." in f or "groupAttributes" in f or "<get-zoomRange>" in f for f in stack):
        return "attributes"
    if any("CommandSink." in f for f in stack):
        return "sink"
    return "other_frame"


def counts(data):
    nodes = {n["id"]: n for n in data["nodes"]}
    parents = {child: n["id"] for n in nodes.values() for child in n.get("children", [])}
    groups, leaves = Counter(), Counter()
    center = 0
    for node, hits in Counter(data["samples"]).items():
        stack = []
        while node is not None:
            stack.append(nodes[node]["callFrame"]["functionName"])
            node = parents.get(node)
        category = classify(stack)
        groups[category] += hits
        if category == "projection" and any("MapCanvasState.<get-centerCoordinates>" in f for f in stack):
            center += hits
        leaves[stack[0]] += hits
    if not groups.total() or groups["outside"] + groups["gc"] == groups.total():
        raise ValueError(f"No named frame stacks; top samples: {leaves.most_common(5)}")
    return groups, leaves, center


def analyze(raw):
    with zipfile.ZipFile(raw) as z:
        manifest = json.loads(z.read("manifest.json"))
        summaries = []
        for n in SIZES:
            worker_results = []
            all_groups, all_leaves = Counter(), Counter()
            all_center = 0
            for worker in manifest["workers"]:
                groups, leaves = Counter(), Counter()
                base, active = [], []
                sampled_us = 0
                center = 0
                pairs = []
                for r in worker["rows"]:
                    if r["features"] != n:
                        continue
                    profile = json.loads(z.read(f"{worker['seed']}/frame-{n}-{r['block']}.cpuprofile"))
                    if len(profile["samples"]) != len(profile["timeDeltas"]):
                        raise ValueError("Incomplete CPU profile")
                    sampled_us += profile["endTime"] - profile["startTime"]
                    g, l, c = counts(profile)
                    groups.update(g)
                    leaves.update(l)
                    center += c
                    base.extend(r["baseline_ns"])
                    active.extend(r["profiled_ns"])
                    pairs.append(100 * (sum(r["profiled_ns"]) / sum(r["baseline_ns"]) - 1))
                all_groups.update(groups)
                all_leaves.update(leaves)
                all_center += center
                worker_results.append(dict(seed=worker["seed"], counts=dict(groups),
                                           projection_center_samples=center,
                                           observed_us_per_sample=sampled_us/groups.total(),
                                           baseline_mean_ms=statistics.mean(base)/1e6,
                                           sampled_mean_ms=statistics.mean(active)/1e6,
                                           baseline_p95_ms=p95(base)/1e6, sampled_p95_ms=p95(active)/1e6,
                                           overhead_pct=100*(sum(active)/sum(base)-1), paired_overheads_pct=pairs))
            summaries.append(dict(features=n, samples=all_groups.total(), workers=worker_results,
                                  center_subset_pct_of_all=round(all_center * 100 / all_groups.total(), 2),
                                  pooled_sample_pct={k: round(v*100/all_groups.total(), 2) for k,v in all_groups.items()},
                                  top_leaf_samples=all_leaves.most_common(15)))
    return dict(checkout=manifest["checkout"], interval_us=manifest["interval_us"], cpu=manifest["cpu"],
                scope="No picker, layout or rasterization. Exclusive named stack buckets; sorting includes z reads. "
                      "Center is a subset of projection, reported against all samples. Percentages are "
                      "sampled stacks, not independently timed or additive p95 latencies. "
                      "Control blocks use the same attached debugger with CPU sampling off.",
                summary=summaries)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest="mode", required=True)
    new = subs.add_parser("collect")
    new.add_argument("directory", type=Path, help="new directory for raw.zip and summary.json")
    new.add_argument("--runs", type=int, default=3)
    replay = subs.add_parser("analyze")
    replay.add_argument("archive", type=Path)
    args = parser.parse_args()
    if args.mode == "analyze":
        print(json.dumps(analyze(args.archive), indent=2))
    else:
        if args.runs < 1:
            parser.error("--runs must be positive")
        raw = collect(args.directory, args.runs)
        (args.directory / "summary.json").write_text(json.dumps(analyze(raw), indent=2) + "\n", encoding="utf-8")
