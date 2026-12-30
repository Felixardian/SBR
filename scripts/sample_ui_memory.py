"""Read-only, two-minute UI-process comparison. Output aggregate KiB only."""
import csv
import re
import subprocess
import sys
import time

PACKAGE = "com.sbr.box.rusttest"
NUMBER = r"(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)"


def read_summary(text):
    def field(name, required=True):
        matches = re.findall(rf"\b{name}:[ \t]*({NUMBER})(?=\s|$)", text)
        if not matches and not required:
            return None
        if len(matches) != 1:
            raise ValueError(f"Missing or ambiguous {name} in App Summary")
        return int(matches[0].replace(",", ""))

    pss = field("TOTAL PSS")
    rss = field("TOTAL RSS")
    graphics = field("Graphics")
    if graphics > pss:
        raise ValueError("Graphics exceeds TOTAL PSS")
    # SwapPss is proportional. Do not silently substitute it for raw Swap.
    return pss, rss, graphics, pss - graphics, field("TOTAL SWAP PSS", False), field("TOTAL SWAP", False)


def adb(*args):
    return subprocess.run(
        ["adb", "shell", *args], capture_output=True, text=True, check=True, timeout=8,
    ).stdout.strip()


def collect(output):
    writer = csv.writer(output, lineterminator="\n")
    writer.writerow(["target_s", "elapsed_s", "total_pss_kib", "rss_kib", "graphics_kib",
                     "ui_less_graphics_kib", "swap_pss_kib", "swap_kib"])
    start = time.monotonic()
    pid = None
    for target in range(0, 121, 10):
        time.sleep(max(0, start + target - time.monotonic()))
        current = adb("pidof", PACKAGE)
        if not re.fullmatch("[1-9][0-9]*", current) or (pid and current != pid):
            raise ValueError("UI process missing, ambiguous or restarted")
        pid = current
        elapsed = time.monotonic() - start
        counters = read_summary(adb("dumpsys", "meminfo", pid))
        if adb("pidof", PACKAGE) != pid:
            raise ValueError("UI process changed during sample")
        writer.writerow([target, f"{elapsed:.2f}", *counters])
        output.flush()


if __name__ == "__main__":
    if sys.argv[1:] != ["--run"]:
        sys.exit("Open the home screen, select glass off, then use --run > run.csv")
    try:
        collect(sys.stdout)
    except (OSError, subprocess.SubprocessError):
        sys.exit("adb unavailable or UI sample failed. Discard partial run.")
    except ValueError as error:
        sys.exit(f"{error}. Discard partial run.")
