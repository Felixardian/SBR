#!/usr/bin/env python3
"""Emulator interop harness: Rust kernel in the real Android VPN
service (x86_64 emulator) against official sing-box servers.

Topology (all deterministic, no internet):
  standalone interop-fetch app (own uid, not excluded from the
  VPN; adb shell uid 2000 sockets are routed around the VPN by
  Android despite `ip route get` showing tun0, and instrumentation
  runs with the VPN app's excluded uid -- both verified on the
  emulator)
    -> TUN (172.19.0.1/30, DNS hijack at 172.19.0.2)
    -> Rust kernel in com.sbr.box.rusttest (app itself excluded)
    -> protocol outbound to 10.0.2.2:<port> (host)
    -> official sing-box 1.15.0-beta.1 inbound (host)
    -> direct with override_address 127.0.0.1
    -> local HTTP echo on 127.0.0.1:18080

The HTTP target name interop.test resolves (via a host DNS
responder the kernel queries through its dns udp server) to
203.0.113.10, an unroutable TEST-NET address. A successful fetch
therefore proves TUN + kernel routing + protocol + server, because
any bypass (no TUN, direct route, leaked shell traffic) cannot
reach 203.0.113.10:18080. direct.test resolves to 10.0.2.2 for the
template/direct check.

Config import/start/reload goes through the debug-only
EmulatorInteropReceiver broadcast (src/debug, never in release):
it writes the dedicated profile, selects it, and reloads or starts
the real service. VPN consent is pre-granted with appops
ACTIVATE_VPN, with a UiAutomator-style dialog tap as fallback.

Every check records PASS/FAIL with a layer attribution
(emulator/jni/vpn-consent/tun/dns/clash-api/protocol:<name>/config).
Failures are never converted to skips; exit code is non-zero when
any check fails. Results go to stdout, summary.json, and
$GITHUB_STEP_SUMMARY when present.
"""
import argparse
import base64
import json
import os
import re
import secrets
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PKG = "com.sbr.box.rusttest"
RECEIVER = f"{PKG}/io.nekohasekai.sfa.debug.EmulatorInteropReceiver"
MAIN_ACTIVITY = f"{PKG}/io.nekohasekai.sfa.compose.MainActivity"
RESULT_PATH = f"/storage/emulated/0/Android/data/{PKG}/files/interop-result.json"

UUID = "b831381d-6324-4d53-ad4f-8cda48b30811"
PASSWORD = "interop-password"
# ss2022 2022-blake3-aes-128-gcm needs a 16-byte base64 key.
SS2022_PASSWORD = base64.b64encode(b"0123456789abcdef").decode()

HTTP_PORT = 18080
DNS_PORT = 15353
PROTOCOLS = [
    "ss2022", "trojan", "vmess", "vless", "vless-vision",
    "hysteria2", "tuic", "anytls",
]
PROTO_PORTS = {name: 21001 + i for i, name in enumerate(PROTOCOLS)}

RESULTS = []


def record(name, layer, ok, detail=""):
    status = "PASS" if ok else "FAIL"
    RESULTS.append({"name": name, "layer": layer, "status": status,
                    "detail": str(detail)[:500]})
    print(f"[{status}] {name} ({layer}) {detail}", flush=True)
    return ok


def run(cmd, timeout=60, check=False):
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True,
                              timeout=timeout)
    except subprocess.TimeoutExpired as error:
        proc = subprocess.CompletedProcess(
            cmd, -1, (error.stdout or b"").decode(errors="replace")
            if isinstance(error.stdout, bytes) else (error.stdout or ""),
            f"timeout after {timeout}s")
    if check and proc.returncode != 0:
        raise RuntimeError(f"{cmd} rc={proc.returncode}: {proc.stdout} {proc.stderr}")
    return proc


def adb(*args, timeout=60):
    return run(["adb", *args], timeout=timeout)


def shell(cmd, timeout=60):
    """adb shell with reliable remote exit code via marker."""
    try:
        proc = adb("shell", f"{cmd}; echo __RC__$?", timeout=timeout)
    except subprocess.TimeoutExpired:
        return -1, f"timeout after {timeout}s: {cmd}"
    out = proc.stdout
    match = re.search(r"__RC__(\d+)\s*$", out.strip())
    rc = int(match.group(1)) if match else proc.returncode
    body = re.sub(r"__RC__\d+\s*$", "", out.strip())
    return rc, body


# ---------------------------------------------------------------- DNS
class DnsResponder(threading.Thread):
    """Minimal A-record responder: interop.test -> target IP,
    direct.test -> 10.0.2.2, AAAA -> empty NOERROR, else NXDOMAIN."""

    def __init__(self, target_ip):
        super().__init__(daemon=True)
        self.target_ip = target_ip
        self.counts = {}
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.bind(("0.0.0.0", DNS_PORT))

    def run(self):
        while True:
            try:
                data, addr = self.sock.recvfrom(2048)
            except OSError:
                return
            try:
                reply = self._answer(data)
            except Exception as error:  # keep serving other queries
                print(f"dns responder error: {error}", flush=True)
                continue
            if reply:
                self.sock.sendto(reply, addr)

    def _answer(self, data):
        if len(data) < 12:
            return None
        txid, _flags, qdcount = data[0:2], data[2:4], int.from_bytes(data[4:6], "big")
        if qdcount < 1:
            return None
        offset = 12
        labels = []
        while offset < len(data) and data[offset] != 0:
            length = data[offset]
            labels.append(data[offset + 1:offset + 1 + length].decode(errors="replace"))
            offset += 1 + length
        qname = ".".join(labels).lower()
        question_end = offset + 5  # root label + qtype + qclass
        qtype = int.from_bytes(data[offset + 1:offset + 3], "big")
        self.counts[qname] = self.counts.get(qname, 0) + 1
        answers = {1: None}  # A
        ip = {"interop.test": self.target_ip,
              "direct.test": "10.0.2.2"}.get(qname)
        if qtype == 1 and ip:
            rcode, ancount = 0, 1
            answer = (b"\xc0\x0c" + (1).to_bytes(2, "big")
                      + (1).to_bytes(2, "big") + (5).to_bytes(4, "big")
                      + (4).to_bytes(2, "big") + socket.inet_aton(ip))
        elif qtype == 28 and ip:  # AAAA: NOERROR, no records
            rcode, ancount, answer = 0, 0, b""
        else:
            rcode, ancount, answer = 3, 0, b""  # NXDOMAIN
        flags = (0x8180 | rcode).to_bytes(2, "big")
        header = (txid + flags + (1).to_bytes(2, "big")
                  + ancount.to_bytes(2, "big") + b"\x00\x00\x00\x00")
        return header + data[12:question_end] + answer


# ---------------------------------------------------------------- HTTP
class EchoHandler(BaseHTTPRequestHandler):
    hits = []

    def do_GET(self):
        EchoHandler.hits.append(self.path)
        body = f"interop-ok {self.path}\n".encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        print(f"http-echo {fmt % args}", flush=True)


# ---------------------------------------------------------------- configs
def tls_server(cert, key, alpn=None):
    tls = {"enabled": True, "certificate_path": cert, "key_path": key}
    if alpn:
        tls["alpn"] = alpn
    return tls


def tls_client(alpn=None):
    tls = {"enabled": True, "server_name": "local.test", "insecure": True}
    if alpn:
        tls["alpn"] = alpn
    return tls


def proto_pair(proto, cert, key):
    """(official inbound, rust outbound) for one protocol; shapes
    mirror sing-box-rust scripts/interop/run_matrix.py."""
    port = PROTO_PORTS[proto]
    listen = {"listen": "0.0.0.0", "listen_port": port}
    server_addr = {"server": "10.0.2.2", "server_port": port}
    if proto == "ss2022":
        inbound = {"type": "shadowsocks", "tag": f"in-{proto}", **listen,
                   "method": "2022-blake3-aes-128-gcm",
                   "password": SS2022_PASSWORD}
        outbound = {"type": "shadowsocks", "tag": "node", **server_addr,
                    "method": "2022-blake3-aes-128-gcm",
                    "password": SS2022_PASSWORD}
    elif proto == "trojan":
        inbound = {"type": "trojan", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "password": PASSWORD}],
                   "tls": tls_server(cert, key)}
        outbound = {"type": "trojan", "tag": "node", **server_addr,
                    "password": PASSWORD, "tls": tls_client()}
    elif proto == "vmess":
        inbound = {"type": "vmess", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "uuid": UUID, "alterId": 0}]}
        outbound = {"type": "vmess", "tag": "node", **server_addr,
                    "uuid": UUID, "security": "auto", "alter_id": 0}
    elif proto == "vless":
        inbound = {"type": "vless", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "uuid": UUID}]}
        outbound = {"type": "vless", "tag": "node", **server_addr,
                    "uuid": UUID}
    elif proto == "vless-vision":
        inbound = {"type": "vless", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "uuid": UUID,
                              "flow": "xtls-rprx-vision"}],
                   "tls": tls_server(cert, key)}
        outbound = {"type": "vless", "tag": "node", **server_addr,
                    "uuid": UUID, "flow": "xtls-rprx-vision",
                    "tls": tls_client()}
    elif proto == "hysteria2":
        inbound = {"type": "hysteria2", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "password": PASSWORD}],
                   "tls": tls_server(cert, key, ["h3"])}
        outbound = {"type": "hysteria2", "tag": "node", **server_addr,
                    "password": PASSWORD, "tls": tls_client(["h3"])}
    elif proto == "tuic":
        inbound = {"type": "tuic", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "uuid": UUID,
                              "password": PASSWORD}],
                   "congestion_control": "bbr",
                   "tls": tls_server(cert, key, ["h3"])}
        outbound = {"type": "tuic", "tag": "node", **server_addr,
                    "uuid": UUID, "password": PASSWORD,
                    "congestion_control": "bbr",
                    "tls": tls_client(["h3"])}
    elif proto == "anytls":
        inbound = {"type": "anytls", "tag": f"in-{proto}", **listen,
                   "users": [{"name": "u", "password": PASSWORD}],
                   "tls": tls_server(cert, key)}
        outbound = {"type": "anytls", "tag": "node", **server_addr,
                    "password": PASSWORD, "tls": tls_client()}
    else:
        raise ValueError(proto)
    return inbound, outbound


def server_config(cert, key, override=True):
    inbounds = [proto_pair(p, cert, key)[0] for p in PROTOCOLS]
    rules = []
    if override:
        rules.append({
            "ip_cidr": ["203.0.113.10/32"], "action": "route",
            "outbound": "direct", "override_address": "127.0.0.1",
        })
    return {
        "log": {"level": "info", "timestamp": True},
        "inbounds": inbounds,
        "outbounds": [{"type": "direct", "tag": "direct"}],
        "route": {"rules": rules, "final": "direct"},
    }


def client_config(outbound):
    """Template shape (tun+mixed+selector+dns hijack+clash_api)
    with the selector defaulting to the given outbound."""
    members = ["direct"] if outbound is None else ["node", "direct"]
    selector_tag = "proxy" if outbound is None else f"proxy-{outbound['type']}"
    outbounds = [{
        "type": "selector", "tag": selector_tag,
        "outbounds": members, "default": members[0],
    }]
    if outbound is not None:
        outbounds.append(outbound)
    outbounds += [{"type": "direct", "tag": "direct"},
                  {"type": "block", "tag": "block"}]
    return {
        "log": {"level": "debug", "timestamp": True},
        "dns": {
            "servers": [
                {"tag": "remote", "type": "udp",
                 "server": "10.0.2.2", "server_port": DNS_PORT},
                {"tag": "local", "type": "local"},
            ],
            "final": "remote",
            "strategy": "prefer_ipv4",
            "disable_cache": True,
        },
        "inbounds": [
            {"type": "tun", "tag": "tun-in",
             "address": ["172.19.0.1/30", "fdfe:dcba:9876::1/126"],
             "auto_route": True, "strict_route": True,
             "mtu": 9000, "stack": "go"},
            {"type": "mixed", "tag": "mixed-in",
             "listen": "127.0.0.1", "listen_port": 2080},
        ],
        "outbounds": outbounds,
        "route": {
            "rules": [{"action": "sniff"},
                      {"action": "hijack-dns", "protocol": "dns"}],
            "final": selector_tag,
            "default_domain_resolver": "remote",
        },
        "experimental": {
            "cache_file": {"enabled": True},
            "clash_api": {"external_controller": "127.0.0.1:9090",
                          "default_mode": "Rule"},
        },
    }


# ---------------------------------------------------------------- device
def broadcast(action, name="", config=None, timeout=150):
    """Send one interop broadcast and wait for its result file.
    While waiting, tap through a possible VPN consent dialog."""
    nonce = secrets.token_hex(6)
    args = ["shell", "am", "broadcast", "-n", RECEIVER,
            "-a", f"com.sbr.box.rusttest.INTEROP_{action}",
            "--es", "nonce", nonce, "--es", "name", name or action.lower()]
    if config is not None:
        encoded = base64.b64encode(
            json.dumps(config).encode()).decode()
        args += ["--es", "config_b64", encoded]
    proc = adb(*args, timeout=30)
    print(f"broadcast {action} {name}: {proc.stdout.strip()} "
          f"{proc.stderr.strip()}", flush=True)
    deadline = time.time() + timeout
    last_tap = 0
    while time.time() < deadline:
        rc, body = shell(f"cat {RESULT_PATH} 2>/dev/null", timeout=15)
        if rc == 0 and body:
            try:
                result = json.loads(body)
            except json.JSONDecodeError:
                result = None
            if result and result.get("nonce") == nonce:
                return result
        if time.time() - last_tap > 6:
            last_tap = time.time()
            tap_vpn_consent()
        time.sleep(1.5)
    return {"ok": False, "error": f"no result within {timeout}s",
            "status": "unknown"}


def tap_vpn_consent():
    """Fallback when appops ACTIVATE_VPN did not pre-grant consent:
    dump the window hierarchy and tap OK/确定/Allow if a VPN
    connection-request dialog is showing."""
    rc, _ = shell("uiautomator dump /sdcard/window_dump.xml", timeout=30)
    if rc != 0:
        return
    rc, xml = shell("cat /sdcard/window_dump.xml", timeout=15)
    if rc != 0 or not xml:
        return
    if not re.search(r"VPN|vpn|连接请求|Connection request", xml):
        return
    for label in ("OK", "确定", "Allow", "允许"):
        match = re.search(
            rf'text="{label}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
            xml)
        if match:
            x = (int(match.group(1)) + int(match.group(3))) // 2
            y = (int(match.group(2)) + int(match.group(4))) // 2
            print(f"tapping VPN consent '{label}' at {x},{y}", flush=True)
            shell(f"input tap {x} {y}", timeout=15)
            return


TOOLS = {}
TUN_OK = False


def http_via_shell(host, path, timeout=25):
    """Fetch http://host:18080/path from adb shell (uid 2000)."""
    url = f"http://{host}:{HTTP_PORT}{path}"
    if TOOLS.get("wget"):
        cmd = f"wget -O - -T 8 {url} 2>/dev/null"
    elif TOOLS.get("nc"):
        cmd = (f"printf 'GET {path} HTTP/1.0\\r\\nHost: {host}\\r\\n\\r\\n' "
               f"| nc -w 8 {host} {HTTP_PORT}")
    else:
        return -1, "no wget/nc in shell"
    return shell(cmd, timeout=timeout)


def http_via_app(host, path, expect, timeout=60, host_header=""):
    """Fetch from the standalone interop-fetch app (own uid, in
    the VPN). Returns (ok, output). This is the authoritative
    data-plane probe: the VPN app excludes itself, adb shell
    sockets bypass the VPN, and instrumentation would run with
    the VPN app's uid."""
    nonce = secrets.token_hex(6)
    cmd = ("am start -n com.sbr.interop.fetch/.FetchActivity "
           f"--es host {host} --ei port {HTTP_PORT} --es path {path} "
           f"--es expect {expect} --es nonce {nonce} ")
    if host_header:
        cmd += f"--es hostHeader {host_header} "
    rc, out = shell(cmd, timeout=30)
    result_path = ("/storage/emulated/0/Android/data/"
                   "com.sbr.interop.fetch/files/interop-fetch-result.json")
    deadline = time.time() + timeout
    while time.time() < deadline:
        rc, body = shell(f"cat {result_path} 2>/dev/null", timeout=15)
        if rc == 0 and body:
            try:
                result = json.loads(body)
            except json.JSONDecodeError:
                result = None
            if result and result.get("nonce") == nonce:
                ok = bool(result.get("ok"))
                print(f"app fetch {host}{path} ok={ok} "
                      f"resolved={result.get('resolved')} "
                      f"local={result.get('local')} "
                      f"error={result.get('error', '')}", flush=True)
                return ok, json.dumps(result)
        time.sleep(1)
    print(f"app fetch {host}{path} timed out waiting for result",
          flush=True)
    return False, "timeout"


def clash_get(path, timeout=10):
    proc = run(["curl", "-sS", "-m", str(timeout),
                f"http://127.0.0.1:19090{path}"], timeout=timeout + 5)
    return proc.returncode, proc.stdout.strip()


# ---------------------------------------------------------------- main
def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--fetch-apk", default="")
    parser.add_argument("--official-bin", required=True)
    parser.add_argument("--out-dir", required=True)
    args = parser.parse_args()
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    nonce = secrets.token_hex(4)

    # --- host servers: cert, official sing-box, DNS, HTTP echo
    cert, key = out_dir / "cert.pem", out_dir / "key.pem"
    run(["openssl", "req", "-x509", "-newkey", "rsa:2048",
         "-keyout", str(key), "-out", str(cert), "-days", "2",
         "-nodes", "-subj", "/CN=local.test",
         "-addext", "subjectAltName=DNS:local.test"],
        timeout=60, check=True)

    override = True
    server_cfg = server_config(str(cert), str(key), override=True)
    (out_dir / "server.json").write_text(json.dumps(server_cfg, indent=2))
    check = run([args.official_bin, "check", "-c",
                 str(out_dir / "server.json")], timeout=30)
    if check.returncode != 0:
        # Official rejected the override rule shape: fall back to
        # answering interop.test with the host's own IP (weaker
        # bypass proof, recorded as such) instead of failing all 8.
        print(f"official check with override failed: "
              f"{check.stdout} {check.stderr}", flush=True)
        override = False
        server_cfg = server_config(str(cert), str(key), override=False)
        (out_dir / "server.json").write_text(
            json.dumps(server_cfg, indent=2))
        check = run([args.official_bin, "check", "-c",
                     str(out_dir / "server.json")], timeout=30)
    record("official-server-config", "config", check.returncode == 0,
           f"override_address={'on' if override else 'OFF (host-IP fallback)'} "
           f"{check.stderr.strip()[:200]}")

    if override:
        target_ip = "203.0.113.10"
    else:
        probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        probe.connect(("8.8.8.8", 80))
        target_ip = probe.getsockname()[0]
        probe.close()

    dns = DnsResponder(target_ip)
    dns.start()
    http = ThreadingHTTPServer(("0.0.0.0", HTTP_PORT), EchoHandler)
    threading.Thread(target=http.serve_forever, daemon=True).start()

    server_log = open(out_dir / "official-server.log", "wb")
    server_proc = subprocess.Popen(
        [args.official_bin, "run", "-c", str(out_dir / "server.json")],
        stdout=server_log, stderr=subprocess.STDOUT)
    time.sleep(2)
    record("official-server-start", "config",
           server_proc.poll() is None,
           f"pid={server_proc.pid} ports={list(PROTO_PORTS.values())}")

    try:
        run_checks(args, out_dir, nonce, dns)
    except Exception as error:  # harness bug: still report layers
        import traceback
        traceback.print_exc()
        record("harness-completed", "emulator", False,
               f"{type(error).__name__}: {error}")
    finally:
        if server_proc.poll() is None:
            server_proc.terminate()
            try:
                server_proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                server_proc.kill()
        rc, logcat = shell("logcat -d -t 20000", timeout=60)
        (out_dir / "logcat.txt").write_text(logcat)
        rc, conn = shell("dumpsys connectivity", timeout=60)
        (out_dir / "dumpsys-connectivity.txt").write_text(conn)

    failed = [r for r in RESULTS if r["status"] == "FAIL"]
    summary = {"passed": len(RESULTS) - len(failed),
               "failed": len(failed), "results": RESULTS}
    (out_dir / "summary.json").write_text(json.dumps(summary, indent=2))
    lines = ["## Emulator interop (Rust kernel, x86_64)",
             "", "| check | layer | result | detail |",
             "|---|---|---|---|"]
    for r in RESULTS:
        detail = r["detail"].replace("|", "\\|").replace("\n", " ")
        lines.append(f"| {r['name']} | {r['layer']} | {r['status']} "
                     f"| {detail} |")
    lines.append("")
    lines.append(f"passed {summary['passed']}/{len(RESULTS)}")
    text = "\n".join(lines) + "\n"
    print(text, flush=True)
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a") as handle:
            handle.write(text)
    return 1 if failed else 0


def run_checks(args, out_dir, nonce, dns):
    global TUN_OK
    # --- emulator / shell tooling probe
    rc, abi = shell("getprop ro.product.cpu.abi", timeout=15)
    rc, sdk = shell("getprop ro.build.version.sdk", timeout=15)
    for tool in ("wget", "nc", "ping", "nslookup"):
        rc, path = shell(f"command -v {tool}", timeout=15)
        TOOLS[tool] = path.strip() if rc == 0 else ""
    record("emulator-boot", "emulator", abi.strip() == "x86_64",
           f"abi={abi.strip()} sdk={sdk.strip()} tools={TOOLS}")

    # --- install + permissions
    proc = adb("install", "-r", "-g", args.apk, timeout=300)
    installed = "Success" in proc.stdout
    record("apk-install", "emulator", installed,
           (proc.stdout + proc.stderr).strip()[:300])
    if not installed:
        for proto in PROTOCOLS:
            record(f"protocol-{proto}", f"protocol:{proto}", False,
                   "apk install failed")
        return
    shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    shell("settings put global private_dns_mode off")
    # Pre-grant VPN consent; dialog tap in broadcast() is fallback.
    for cmd in (f"appops set {PKG} ACTIVATE_VPN allow",
                f"appops set --uid {PKG} ACTIVATE_VPN allow"):
        rc, out = shell(cmd, timeout=15)
        print(f"{cmd} rc={rc} {out}", flush=True)
    rc, out = shell(f"appops get {PKG} ACTIVATE_VPN", timeout=15)
    print(f"appops get ACTIVATE_VPN: {out}", flush=True)
    # Foreground activity: FGS start from a background broadcast
    # would be rejected on modern Android.
    shell(f"am start -n {MAIN_ACTIVITY}", timeout=30)
    time.sleep(5)

    # --- JNI proof via native version
    result = broadcast("STATUS", "status", timeout=60)
    version = str(result.get("version", ""))
    record("jni-native-version", "jni",
           bool(version) and "unavailable" not in version,
           f"version={version} status={result.get('status')}")

    if args.fetch_apk:
        proc = adb("install", "-r", "-g", args.fetch_apk, timeout=300)
        record("fetch-apk-install", "emulator", "Success" in proc.stdout,
               (proc.stdout + proc.stderr).strip()[:200])
    # Baseline (no VPN yet): shell -> host echo over emulator NAT.
    # If this fails, the shell probe method itself is broken and
    # shell results below are diagnostics only.
    rc, body = http_via_shell("10.0.2.2", f"/baseline-{nonce}")
    record("shell-host-baseline", "emulator", nonce in body,
           f"rc={rc} body={body.strip()[:120]!r}")

    # --- template config: selector direct, TUN + DNS hijack
    template = client_config(None)
    (out_dir / "client-template.json").write_text(
        json.dumps(template, indent=2))
    result = broadcast("APPLY", "template", template)
    started = bool(result.get("ok"))
    record("template-start", "vpn-consent/tun", started,
           f"mode={result.get('mode')} status={result.get('status')} "
           f"error={result.get('error', '')}")

    adb("forward", "tcp:19090", "tcp:9090", timeout=15)
    adb("forward", "tcp:12080", "tcp:2080", timeout=15)

    if started:
        # System DNS: shell resolver must see the hijack address,
        # and a direct.test fetch must query our responder through
        # the kernel (count delta) and return the echo body.
        rc, conn = shell("dumpsys connectivity | grep -i -m 20 "
                         "'172.19\\|DnsAddresses\\|VPN'", timeout=30)
        print(f"dumpsys connectivity (filtered):\n{conn}", flush=True)
        rc, routes = shell("ip route; ip -6 route; ip addr show tun0; "
                           "ip route get 10.0.2.2; ip rule", timeout=15)
        print(f"shell routes:\n{routes}", flush=True)
        rc, counters_before = shell("grep tun0 /proc/net/dev", timeout=15)
        # Layer isolation: TUN TCP to an IP literal (no DNS). If
        # this passes but the name fetch fails, the fault is DNS
        # hijack/resolution, not the TUN data plane.
        path = f"/tun-ip-{nonce}"
        ok, body = http_via_app("10.0.2.2", path, nonce)
        rc = 0 if ok else 1
        rc, counters_after = shell("grep tun0 /proc/net/dev", timeout=15)
        print(f"tun0 counters before:\n{counters_before}\n"
              f"tun0 counters after:\n{counters_after}", flush=True)
        TUN_OK = ok
        record("tun-tcp-direct-ip", "tun", TUN_OK,
               f"app-uid fetch ok={ok}")
        # ICMP to the hijack address is answered locally by the
        # kernel stack: isolates fd read/write + stack from the
        # TCP bridge/dial path.
        rc, out = shell("timeout 8 ping -c 1 -W 2 172.19.0.2", timeout=15)
        print(f"diagnostic shell ping hijack addr rc={rc}: {out.strip()[:200]}",
              flush=True)
        dns_before = dns.counts.get("direct.test", 0)
        path = f"/template-{nonce}"
        ok, body = http_via_app("direct.test", path, nonce)
        dns_delta = dns.counts.get("direct.test", 0) - dns_before
        record("dns-hijack-direct-fetch", "dns",
               ok and dns_delta > 0,
               f"app-uid fetch ok={ok} dns_queries_delta={dns_delta}")
        if TOOLS.get("ping"):
            rc, out = shell("timeout 8 ping -c 1 -W 2 interop.test", timeout=15)
            resolved = re.search(r"\((\d+\.\d+\.\d+\.\d+)\)", out)
            print(f"diagnostic shell ping interop.test resolved="
                  f"{resolved.group(1) if resolved else '?'} "
                  f"expected={dns.target_ip}", flush=True)
        # Clash API + traffic counters.
        rc, version_body = clash_get("/version")
        record("clash-api-version", "clash-api", rc == 0 and bool(version_body),
               version_body[:160])
        proc = run(["curl", "-sS", "-m", "3",
                    "http://127.0.0.1:19090/traffic"], timeout=10)
        traffic = proc.stdout.strip().splitlines()
        record("clash-api-traffic", "clash-api",
               bool(traffic) and '"up"' in traffic[0],
               traffic[0][:160] if traffic else "no traffic sample")
        rc, conns = clash_get("/connections")
        totals = {}
        try:
            parsed = json.loads(conns)
            totals = {"up": parsed.get("uploadTotal"),
                      "down": parsed.get("downloadTotal")}
        except json.JSONDecodeError:
            pass
        record("traffic-counters", "clash-api",
               (totals.get("down") or 0) > 0,
               f"uploadTotal={totals.get('up')} "
               f"downloadTotal={totals.get('down')}")
        # Mixed inbound through adb forward + SOCKS5 hostname.
        path = f"/mixed-{nonce}"
        proc = run(["curl", "-sS", "-m", "15", "--socks5-hostname",
                    "127.0.0.1:12080",
                    f"http://direct.test:{HTTP_PORT}{path}"],
                   timeout=25)
        record("mixed-inbound-socks5", "tun",
               nonce in proc.stdout,
               f"rc={proc.returncode} body={proc.stdout.strip()[:120]!r} "
               f"{proc.stderr.strip()[:120]}")

    result = broadcast("STATUS", "after-template", timeout=60)
    print(f"native_status after template: "
          f"{json.dumps(result.get('native_status'))}", flush=True)

    # --- 8 protocols: reload config per protocol, fetch via shell
    for proto in PROTOCOLS:
        _, outbound = proto_pair(proto, "", "")
        config = client_config(outbound)
        (out_dir / f"client-{proto}.json").write_text(
            json.dumps(config, indent=2))
        result = broadcast("APPLY", proto, config)
        if not result.get("ok"):
            record(f"protocol-{proto}", f"protocol:{proto}", False,
                   f"apply mode={result.get('mode')} "
                   f"status={result.get('status')} "
                   f"error={result.get('error', '')}")
            continue
        path = f"/proto-{proto}-{nonce}"
        dns_before = dns.counts.get("interop.test", 0)
        ok, attempts = False, 0
        max_attempts = 3 if TUN_OK else 1
        for attempts in range(1, max_attempts + 1):
            # By name: exercises DNS hijack on every reload too.
            # interop.test -> 203.0.113.10 (unroutable), so success
            # still proves TUN + protocol + server override.
            ok, _ = http_via_app("interop.test", path, nonce)
            if ok:
                break
            time.sleep(3)
        dns_delta = dns.counts.get("interop.test", 0) - dns_before
        hit = path in EchoHandler.hits
        record(f"protocol-{proto}", f"protocol:{proto}",
               ok and hit,
               f"attempts={attempts} app-uid fetch ok={ok} "
               f"server_hit={hit} dns_queries_delta={dns_delta}")
        # Isolation: same outbound via mixed inbound (no TUN).
        # Mixed PASS + TUN FAIL attributes the fault to the TUN
        # bridge/route path; both FAIL attributes it to the
        # outbound dial itself.
        rc, proxies = clash_get("/proxies")
        print(f"clash proxies after {proto} apply: {proxies[:400]}",
              flush=True)
        mixed_path = f"/proto-{proto}-mixed-{nonce}"
        proc = run(["curl", "-sS", "-m", "15", "--socks5",
                    "127.0.0.1:12080",
                    f"http://{dns.target_ip}:{HTTP_PORT}{mixed_path}"],
                   timeout=25)
        record(f"protocol-{proto}-mixed", f"protocol:{proto}",
               nonce in proc.stdout and mixed_path in EchoHandler.hits,
               f"rc={proc.returncode} body={proc.stdout.strip()[:100]!r} "
               f"{proc.stderr.strip()[:100]}")

    # --- negative control: after stop, the fetch must fail
    result = broadcast("STOP", "stop", timeout=120)
    record("service-stop", "tun", bool(result.get("ok")),
           f"status={result.get('status')} error={result.get('error', '')}")
    time.sleep(6)  # outlive the 5s DNS TTL
    path = f"/leak-{nonce}"
    ok, _ = http_via_app(dns.target_ip, path, nonce,
                         host_header="interop.test")
    record("no-leak-after-stop", "tun", not ok,
           f"app-uid fetch ok={ok} (must be False)")


if __name__ == "__main__":
    sys.exit(main())
