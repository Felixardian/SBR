"""Run against installed debug + androidTest packages on an isolated emulator."""
import http.server
import os
import pathlib
import ssl
import subprocess
import tempfile
import threading

serial = os.environ["ANDROID_SERIAL"]
if not serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator")
package = "com.sbr.box.native"
port = 18463


def adb(*args, **kwargs):
    return subprocess.run(["adb", "-s", serial, *args], check=True, **kwargs)


class LocalFeed(http.server.BaseHTTPRequestHandler):
    count = 0

    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/data" or "no-cache" not in self.headers.get("Cache-Control", ""):
            return self.send_error(400)
        LocalFeed.count += 1
        n = LocalFeed.count
        if n == 5:
            return self.send_error(503)
        body = b'{"outbounds":[{"type":"direct","tag":"first"}]}'
        if n == 2:
            body = body.replace(b"first", b"second")
        if n == 3:
            body = b'{'
        if n == 4:
            body = b'{"outbounds":[{"type":"not-a-protocol"}]}'
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        if n != 6:
            self.send_header("Subscription-Userinfo", "upload=10; download=20; total=100" if n == 1
                             else "upload=12; download=40; total=200; expire=1893456000")
        self.end_headers()
        self.wfile.write(body)


with tempfile.TemporaryDirectory() as tmp:
    path = pathlib.Path(tmp)
    config = path / "test.cnf"
    config.write_text("[req]\nprompt=no\ndistinguished_name=dn\nx509_extensions=ext\n"
                      "[dn]\nCN=localhost\n[ext]\nsubjectAltName=DNS:localhost\n")
    cert = path / "cert"
    key = path / "key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-config", config, "-keyout", key, "-out", cert], check=True, stderr=subprocess.DEVNULL)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    with http.server.HTTPServer(("127.0.0.1", port), LocalFeed) as server:
        server.socket = ctx.wrap_socket(server.socket, server_side=True)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        addr = f"tcp:{port}"
        adb("reverse", "--no-rebind", addr, addr)
        try:
            adb("shell", "run-as", package, "mkdir", "-p", "cache")
            adb("shell", "-T", "run-as", package, "tee", "cache/rs6-test.crt",
                input=cert.read_bytes(), stdout=subprocess.DEVNULL)
            result = adb("shell", "am", "instrument", "-w", "-e", "loopback", "true", "-e", "class",
                         "com.sbr.nativeapp.BatchSixDeviceTest#loopbackSubscription",
                         package + ".test/androidx.test.runner.AndroidJUnitRunner",
                         text=True, stdout=subprocess.PIPE)
            print(result.stdout)
            if "OK (1 test)" not in result.stdout or LocalFeed.count != 6:
                raise SystemExit(f"Loopback validation failed after {LocalFeed.count} requests")
            print("HTTPS requests verified:", LocalFeed.count)
        finally:
            adb("reverse", "--remove", addr)
            server.shutdown()
