#!/usr/bin/env bash
# Build a PIE for PackageManager extraction in nativeLibraryDir (no runtime download).
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME}/ndk/26.3.11579264}"
case "$(uname -s)" in Darwin) host=darwin-x86_64;; Linux) host=linux-x86_64;; *) exit 2;; esac
bin="$ndk/toolchains/llvm/prebuilt/$host/bin"
export CC="$bin/aarch64-linux-android26-clang" AR="$bin/llvm-ar" RANLIB="$bin/llvm-ranlib" STRIP="$bin/llvm-strip"
test -x "$CC"
version=3.22.2
sha=b9c1cc6c7e16152e0fff7921bd3a88d9d242c4670edf4df6ef815e89d9b260a4
dest="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$root/build" "$dest"
cd "$root/build"
archive="iperf-$version.tar.gz"
if [[ ! -f "$archive" ]]; then
    curl --proto '=https' --proto-redir '=https' -fsSL --retry 3 "https://downloads.es.net/pub/iperf/$archive" -o "$archive.part"
    mv "$archive.part" "$archive"
fi
echo "$sha  $archive" | shasum -a 256 -c -
src="$(mktemp -d "$root/build/iperf.XXXXXXXX")"
tar -xzf "$archive" -C "$src" --strip-components=1
cd "$src"
# Android's Zygote may leave SIGUSR1 blocked across exec. The upstream
# Android pthread_cancel shim uses it to stop the UDP receiver thread.
# Unblock only that signal, only in the standalone client process.
python3 - <<'PY'
from pathlib import Path
path = Path("src/main.c")
data = path.read_text()
start = "main(int argc, char **argv)\n{"
assert data.count(start) == 1
path.write_text(data.replace(start, start + """
    sigset_t cancel_signal;
    sigemptyset(&cancel_signal);
    sigaddset(&cancel_signal, SIGUSR1);
    if (sigprocmask(SIG_UNBLOCK, &cancel_signal, NULL) != 0) return 1;
"""))
PY
export CFLAGS="-O2 -fPIE -fstack-protector-strong -D_FORTIFY_SOURCE=2"
export LDFLAGS="-pie -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now"
./configure --host=aarch64-linux-android --disable-shared --enable-static --without-openssl --without-sctp
make -C src -j2 iperf3
"$STRIP" -o "$dest/libiperf3.so" src/iperf3
chmod 755 "$dest/libiperf3.so"
