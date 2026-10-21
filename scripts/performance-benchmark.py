#!/usr/bin/env python3
"""Record reproducible Veiled report metadata and compare repeated run totals."""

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
    for run in runs:
        for stage in run["report"]["stages"]:
            for domain in ("executionDurationNanos", "queueWaitNanos", "wallDurationNanos"):
                samples.setdefault((stage["stage"], domain), []).append(stage[domain])
    for (stage, domain), values in sorted(samples.items()):
        if not any(values):
            continue
        ordered = sorted(values)
        p95 = ordered[max(0, math.ceil(len(ordered) * .95) - 1)]
        print(f"{stage} {domain}: median={statistics.median(values) / 1e6:.3f}ms "
              f"p95={p95 / 1e6:.3f}ms max={max(values) / 1e6:.3f}ms")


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
