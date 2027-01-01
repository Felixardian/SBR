#!/usr/bin/env python3
"""Read only RsBox :core CPU at two instants. Never requests root or reads logs.

Run on a host with one connected Android device. The release app may disallow
/proc access. In that case use a debuggable build with run-as, or System Trace.
The output contains only counters, numeric IDs and allowlisted worker labels.
"""
import argparse
import json
import re
import shlex
import subprocess
import sys
import time


def shell(command):
    reply = subprocess.run(["adb", "shell", command], capture_output=True,
                           text=True, timeout=45, check=False)
    if reply.returncode:
        raise RuntimeError("adb command unavailable or access denied")
    return reply.stdout.strip()


def parse_stat(line):
    # Field 2 is a parenthesized comm which can contain spaces or ')'.
    ident, rest = line.split(" (", 1)
    name, tail = rest.rsplit(") ", 1)
    fields = tail.split()
    cpu = int(fields[11]) + int(fields[12])
    label = name if re.fullmatch(
        r"(?:sb-tun-(?:read|write)|singbox-ffi|sbffi-hub-[a-z-]+|"
        r"tokio-runtime-w|DefaultDispatch|rust-core-[a-z-]+|"
        r"tailscale-statu|RenderThread|main|Jit thread pool|HeapTaskDaemon)", name
    ) else "other"
    return int(ident), (int(fields[19]), cpu, label)


def measure(package):
    pid = shell("pidof " + package + ":core")
    if not pid.isdigit():
        raise RuntimeError("expected exactly one running :core process")
    base = "/proc/" + pid
    command = ("cat " + base + "/stat || exit 1; "
               "for f in " + base + "/task/*/stat; do cat \"$f\" 2>/dev/null || :; done")
    # One shell round trip per boundary. run-as is available on debug builds.
    for cmd in (command, "run-as " + package + " sh -c " + shlex.quote(command)):
        try:
            lines = shell(cmd).splitlines()
            proc, info = parse_stat(lines[0])
            threads = dict(parse_stat(row) for row in lines[1:])
            if proc == int(pid) and threads:
                return time.monotonic(), proc, info, threads
        except (RuntimeError, ValueError, IndexError):
            continue
    raise RuntimeError("cannot read :core thread counters, use a debuggable build or System Trace")


def compare(start, end, hz):
    t0, p0, first, old = start
    t1, p1, last, new = end
    if p0 != p1 or first[0] != last[0] or last[1] < first[1]:
        raise RuntimeError(":core restarted or counters regressed, repeat the measurement")
    elapsed = t1 - t0
    seconds = (last[1] - first[1]) / hz
    rows = []
    for tid, (birth, ticks, label) in new.items():
        previous = old.get(tid)
        if previous is None or previous[0] != birth:
            continue
        delta = (ticks - previous[1]) / hz
        if delta < 0:
            raise RuntimeError("thread counter regressed")
        rows.append(dict(tid=tid, worker=label, seconds=delta,
                         single_core_pct=round(100 * delta / elapsed, 6)))
    return dict(wall_seconds=round(elapsed, 3), hz=hz, process_seconds=seconds,
                single_core_pct=round(100 * seconds / elapsed, 6),
                under_budget=(seconds < 60 * elapsed / 3600) if elapsed >= 3600 else None,
                short_lived_or_sampling_seconds=round(seconds - sum(r["seconds"] for r in rows), 4),
                threads=sorted(rows, key=lambda row: -row["seconds"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default="com.sbr.box.rusttest")
    parser.add_argument("--seconds", type=int, default=3600)
    parser.add_argument("--hz", type=int, help="device CLK_TCK if getconf is unavailable")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", args.package):
        parser.error("invalid application ID")
    hz = args.hz if args.hz is not None else int(shell("getconf CLK_TCK"))
    if hz <= 0 or args.seconds <= 0:
        parser.error("expected positive clock frequency and duration")
    start = measure(args.package)
    print("Baseline recorded. Leave the device idle.", file=sys.stderr, flush=True)
    time.sleep(args.seconds)
    print(json.dumps(compare(start, measure(args.package), hz), indent=2))


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, FileNotFoundError, ValueError, subprocess.TimeoutExpired) as error:
        sys.exit(str(error) if isinstance(error, RuntimeError) else
                 "Check adb, device access and getconf CLK_TCK, or specify --hz explicitly.")
