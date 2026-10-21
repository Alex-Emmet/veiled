#!/usr/bin/env python3
"""Record reproducible workloads and compare run totals and pooled operation histograms."""

import argparse
import datetime
import json
import math
import pathlib
import platform
import statistics
import subprocess


def record(args):
    report = json.loads(args.report.read_text())
    if report.get("formatVersion") != 1:
        raise ValueError("Unsupported performance report format")
    cpu = platform.processor()
    cpuinfo = pathlib.Path("/proc/cpuinfo")
    if cpuinfo.exists():
        cpu = next((line.split(":", 1)[1].strip() for line in cpuinfo.read_text().splitlines()
                    if line.startswith("model name")), cpu)
    java = subprocess.run(["java", "--version"], capture_output=True, text=True, check=True).stdout.strip()
    environment = {
        "minecraftVersion": args.minecraft, "veiledVersion": args.veiled,
        "javaVersion": java, "mapId": args.map, "mapRevision": args.revision,
        "participants": args.participants, "simulationDistance": args.simulation_distance,
        "viewDistance": args.view_distance, "cpu": cpu, "platform": platform.platform(),
        "jvmArguments": args.jvm_arguments, "configuration": args.configuration,
        "cache": args.cache, "workload": args.workload,
    }
    result = {"recordedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "environment": environment, "report": report}
    # Never silently replace a prior run.
    with args.output.open("x") as output:
        json.dump(result, output, indent=2)
    print(args.output)


def compare(args):
    runs = [json.loads(path.read_text()) for path in args.runs]
    baseline = runs[0]["environment"]
    if any(run["environment"] != baseline for run in runs[1:]):
        raise ValueError("Runs have different environments or workloads; compare equivalent runs separately")
    print(f'{baseline["workload"]}: {len(runs)} runs, {baseline["participants"]} participants, {baseline["cache"]} caches')
    samples = {}
    histograms = {}
    quantities = {}
    for run in runs:
        for stage in run["report"]["stages"]:
            for domain in ("executionDurationNanos", "queueWaitNanos", "wallDurationNanos"):
                samples.setdefault((stage["stage"], domain), []).append(stage[domain])
            for domain in ("execution", "queueWait", "wall"):
                metric = stage.get(domain, {})
                if not metric.get("count"):
                    continue
                key = (stage["stage"], domain)
                histogram = metric["histogram"]
                pooled = histograms.setdefault(key, [0] * len(histogram))
                if len(pooled) != len(histogram):
                    raise ValueError("Histogram formats differ")
                for i, count in enumerate(histogram):
                    pooled[i] += count
        for key, value in run["report"].get("counters", {}).items():
            quantities.setdefault(("counter", key), []).append(value)
        for key, value in run["report"].get("gauges", {}).items():
            quantities.setdefault(("gauge", key), []).append(value)
        for startup in run["report"].get("startups", []):
            quantities.setdefault(("startup", "wallDurationNanos"), []).append(startup["wallDurationNanos"])
        for publication in run["report"].get("publications", []):
            for key in ("publicationWallNanos", "captureWallNanos", "workerQueueNanos", "acousticCompilationNanos",
                        "navigationCompilationNanos", "navigationArtifactBytes", "capturedSections", "reusedSections"):
                quantities.setdefault(("publication", key), []).append(publication[key])
            for key, value in (publication.get("navigation") or {}).items():
                quantities.setdefault(("graph", key), []).append(value)
    for (stage, domain), values in sorted(samples.items()):
        if not any(values):
            continue
        ordered = sorted(values)
        p95 = ordered[max(0, math.ceil(len(ordered) * .95) - 1)]
        print(f"run totals {stage} {domain}: median={statistics.median(values) / 1e6:.3f}ms "
               f"p95={p95 / 1e6:.3f}ms max={max(values) / 1e6:.3f}ms")
    for (stage, domain), buckets in sorted(histograms.items()):
        count = sum(buckets)
        def percentile(fraction):
            target = max(1, math.ceil(count * fraction))
            seen = 0
            for i, bucket in enumerate(buckets):
                seen += bucket
                if seen >= target:
                    return ((1 << i) - 1) / 1e6
        print(f"operations {stage} {domain}: n={count} p50<={percentile(.5):.3f}ms "
              f"p95<={percentile(.95):.3f}ms p99<={percentile(.99):.3f}ms")
    for (domain, key), values in sorted(quantities.items()):
        print(f"{domain} {key}: median={statistics.median(values):g} max={max(values):g}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    capture = commands.add_parser("record")
    capture.add_argument("--report", required=True, type=pathlib.Path)
    capture.add_argument("--output", required=True, type=pathlib.Path)
    for name in ("workload", "map", "minecraft", "veiled"):
        capture.add_argument("--" + name, required=True)
    for name in ("revision", "participants", "simulation-distance", "view-distance"):
        capture.add_argument("--" + name, required=True, type=int)
    capture.add_argument("--cache", choices=("cold", "warm"), required=True)
    capture.add_argument("--jvm-arguments", default="")
    capture.add_argument("--configuration", default="")
    capture.set_defaults(handler=record)
    comparison = commands.add_parser("compare")
    comparison.add_argument("runs", nargs="+", type=pathlib.Path)
    comparison.set_defaults(handler=compare)
    args = parser.parse_args()
    args.handler(args)


if __name__ == "__main__":
    main()
