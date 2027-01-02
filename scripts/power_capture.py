#!/usr/bin/env python3
"""Sample a running debug RsBox service. Stdout is JSONL, never raw adb output.
Use a short --stacks run to diagnose, then a separate 3600s run to measure.
No logcat, configuration access, privilege changes, app restart or persistent sampler.
"""
import argparse
from collections import Counter
import json
import re
import subprocess
import sys
import time

NAMES = {"main", "sb-tun-read", "sb-tun-write", "singbox-ffi", "RenderThread",
         "HeapTaskDaemon", "FinalizerDaemon", "Signal Catcher", "binder",
         "coroutine", "tokio", "hub", "other"}
IDENTITY = ("pid", "start_ticks", "started", "generation", "hz")
FIELDS = set("""tun_read tun_written tun_tcp_read tun_tcp_written tun_udp_read
tun_udp_written tun_ack_read tun_ack_written tun_dns_read tun_dns_written
tun_write_dropped tcp_keepalive_generated yamux_ping_written grpc_ping_attempts
dns_udp_sent dns_stream_written dns_https_submitted dns_quic_submitted
dns_reuse_probe_written probe_started probe_head_written dial_attempts dial_failures
dial_timeouts tls_attempts tls_failures tls_timeouts dial_suppressed circuit_opened
circuit_half_open circuit_recovered circuit_evicted""".split())


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def adb(*args):
    p = subprocess.run(["adb", "shell", *args], capture_output=True, timeout=30,
                       text=True, errors="replace")
    require(p.returncode == 0, "adb command failed")
    return p.stdout


def sample(package, service):
    component = package + "/io.nekohasekai.sfa.bg." + service
    reply = adb("dumpsys", "activity", "service", component, "rsbox-power")
    rows = [line.strip()[12:] for line in reply.splitlines()
            if line.strip().startswith("RSBOX_POWER ")]
    require(len(rows) == 1 and rows[0].startswith("{"),
            "expected one debug service with power counters, check service and core build")
    obj = json.loads(rows[0])
    for k in IDENTITY + ("elapsed_ms", "cpu_ms", "uid_rx", "uid_tx", "missed"):
        require(type(obj[k]) is int, "non-numeric snapshot")
    require(obj["pid"] > 0 and obj["hz"] > 0 and obj["tasks"], "no task counters")
    require(FIELDS <= obj["power"].keys(), "core is missing required counters")
    require(all(type(obj["power"][k]) is int and obj["power"][k] >= 0 for k in FIELDS),
            "invalid counter")
    return obj


def tasks(row):
    result = {}
    for tid, start, ticks, name in row["tasks"]:
        require(all(type(n) is int and n >= 0 for n in (tid, start, ticks)) and
                tid > 0 and (tid, start) not in result, "invalid task")
        result[tid, start] = (ticks, name if name in NAMES else "other")
    return result


def compare(a, b):
    require(all(a[k] == b[k] for k in IDENTITY), "process or service changed, discard run")
    wall = (b["elapsed_ms"] - a["elapsed_ms"]) / 1000
    cpu = (b["cpu_ms"] - a["cpu_ms"]) / 1000
    require(wall > 0 and cpu >= 0, "invalid device clocks")
    delta = {k: b["power"][k] - a["power"][k] for k in sorted(FIELDS)}
    require(min(delta.values()) >= 0, "counter reset, discard run")
    before, after = tasks(a), tasks(b)
    paired = before.keys() & after.keys()
    rows = []
    for key in paired:
        ticks = after[key][0] - before[key][0]
        require(ticks >= 0, "thread clock reversed")
        seconds = ticks / a["hz"]
        rows.append(dict(tid=key[0], start=key[1], name=after[key][1], cpu_s=seconds,
                         core_pct=round(seconds * 100 / wall, 5),
                         process_pct=round(seconds * 100 / cpu, 4) if cpu else None))
    uid = {k: b[k] - a[k] if 0 <= a[k] <= b[k] else None for k in ("uid_rx", "uid_tx")}
    return dict(wall_s=wall, cpu_s=cpu, core_pct=round(cpu * 100 / wall, 6),
                unpaired_or_rounding_s=round(cpu - sum(r["cpu_s"] for r in rows), 6),
                born=len(after) - len(paired), exited=len(before) - len(paired),
                missed=[a["missed"], b["missed"]], uid_packets=uid, power=delta,
                threads=sorted(rows, key=lambda r: (-r["cpu_s"], r["tid"])))


def frames(text, wanted):
    # debuggerd -b emits a native backtrace, not an on-CPU sample. Keep only
    # module names from a fixed set and module-relative PCs. Never paths,
    # registers, arguments, exceptions, mappings, raw lines or thread names.
    libs = {"libsingbox_ffi.so", "libbox.so", "libsingbox.so", "libsbr.so", "libsbr_jni.so",
            "libc.so", "libart.so", "libflutter.so", "libandroid_runtime.so",
            "libutils.so", "libbinder.so", "libc++.so", "libc++_shared.so"}
    result = {}
    tid = None
    for line in text.splitlines():
        match = re.search(r"\b(?:sysTid|tid)\s*[:= ]\s*(\d+)\b", line)
        if match:
            tid = int(match[1])
            continue
        frame = re.match(r"\s*#\d+\s+pc\s+([a-fA-F0-9]{1,16})\s+(\S+)", line)
        if tid not in wanted or not frame:
            continue
        module = frame[2].split("/")[-1]
        if module not in libs:
            module = "other"
        stack = result.setdefault(tid, [])
        if len(stack) < 40:
            stack.append((module, frame[1]))
    return result


def capture(package, snap, hot):
    try:
        require(adb("pidof", package + ":core").strip() == str(snap["pid"]),
                "wrong process")
        trace = frames(adb("debuggerd", "-b", str(snap["pid"])), hot)
        require(adb("pidof", package + ":core").strip() == str(snap["pid"]),
                "changed process")
        if trace:
            return trace
    except (ValueError, OSError, subprocess.SubprocessError):
        pass
    return None


def emit(**kw):
    print(json.dumps(kw, ensure_ascii=True, allow_nan=False), flush=True)


def run(args):
    first = prev = sample(args.package, args.service)
    begin = time.monotonic()
    emit(event="ready", hz=first["hz"], mode="profile" if args.stacks else "measure")
    burst = 0
    windows = 0
    matched = Counter()
    while True:
        seconds = (prev["elapsed_ms"] - first["elapsed_ms"]) / 1000
        if seconds >= args.seconds:
            break
        time.sleep(min(args.interval, args.seconds - seconds))
        current = sample(args.package, args.service)
        part = compare(prev, current)
        windows += 1
        emit(event="window", index=windows, **part)
        for row in part["threads"]:
            matched[row["tid"], row["start"], row["name"]] += row["cpu_s"]
        hot = {r["tid"] for r in part["threads"] if r["core_pct"] >= args.hot}
        if args.stacks and hot and burst < 3:
            burst += 1
            stack = capture(args.package, current, hot)
            emit(event="backtrace", index=windows, frames=stack,
                 missing=sorted(hot - set(stack or {})))
        prev = current
    whole = compare(first, prev)
    eligible = not args.stacks and args.seconds == 3600 and 3600 <= whole["wall_s"] <= 3610
    passed = whole["cpu_s"] < 60 if eligible else None
    emit(event="summary", host_wall_s=round(time.monotonic() - begin, 3),
         windows=windows, backtraces_attempted=burst, core_hour_pass=passed,
         sampled_threads=[dict(tid=k[0], start=k[1], name=k[2], cpu_s=round(v, 6),
                              core_pct=round(v * 100 / whole["wall_s"], 6))
                          for k, v in matched.most_common()], **whole)
    return 1 if passed is False else 2 if args.seconds == 3600 and not args.stacks and not eligible else 0


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--package", default="com.sbr.box.rusttest")
    p.add_argument("--service", choices=("VPNService", "ProxyService"), default="VPNService")
    p.add_argument("--seconds", type=int, default=3600)
    p.add_argument("--interval", type=int, default=3600)
    p.add_argument("--stacks", action="store_true")
    p.add_argument("--hot", type=float, default=5.0, help="single-core percent")
    args = p.parse_args()
    if (not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", args.package)
            or min(args.interval, args.seconds) <= 0 or not 0 < args.hot <= 100):
        p.error("invalid package or sampling options")
    try:
        return run(args)
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError):
        sys.exit("Invalid sample. Check adb, active debug service, new core, clocks and restarts.")


if __name__ == "__main__":
    sys.exit(main())
