import contextlib
import io
import json
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import power_capture as pc


def sample(ms=0, cpu=0):
    return dict(pid=42, generation=7, start_ticks=100, started=9, elapsed_ms=ms, cpu_ms=cpu,
                hz=100, uid_rx=-1, uid_tx=20, missed=0,
                tasks=[[7, 1, cpu // 20, "singbox-ffi"], [8, 1, 1, "other"]],
                power=dict.fromkeys(pc.FIELDS, 0))


class TestPower(unittest.TestCase):
    def test_reuse_missing_uid_and_unpaired(self):
        a, b = sample(), sample(2000, 400)
        b["tasks"][1][1] = 2
        b["uid_tx"] += 10
        b["power"]["tun_read"] += 2
        result = pc.compare(a, b)
        self.assertEqual((result["born"], result["exited"]), (1, 1))
        self.assertEqual(result["threads"][0]["core_pct"], 10)
        self.assertEqual(result["threads"][0]["process_pct"], 50)
        self.assertEqual(result["unpaired_or_rounding_s"], .2)
        self.assertEqual(result["power"]["tun_read"], 2)
        self.assertEqual(result["uid_packets"], {"uid_rx": None, "uid_tx": 10})

    def test_restart_reset_invalid_clocks(self):
        for k in pc.IDENTITY:
            b = sample(2000, 0)
            b[k] += 1
            with self.assertRaises(ValueError):
                pc.compare(sample(), b)
        a = sample()
        a["power"]["tls_failures"] = 1
        with self.assertRaises(ValueError):
            pc.compare(a, sample(2000, 0))
        with self.assertRaises(ValueError):
            pc.compare(sample(), sample())

    def test_no_raw_text_or_paths(self):
        raw = ('tid: 123\n#00 pc 1234 /tmp/hidden.so (example)\n'
               '"runtime" sysTid=42\n#00 pc 00abc /tmp/libsingbox_ffi.so (ignored)\n'
               '#01 pc 12 /tmp/unknown.so (example)\n')
        self.assertEqual(pc.frames(raw, {42}), {42: [("libsingbox_ffi.so", "00abc"),
                                                     ("other", "12")]})
        with patch.object(pc, "adb", return_value="metadata\n RSBOX_POWER "+json.dumps(sample())):
            self.assertEqual(pc.sample("a.b", "VPNService")["pid"], 42)
        with patch.object(pc, "adb", return_value="RSBOX_POWER unavailable"):
            with self.assertRaises(ValueError):
                pc.sample("a.b", "VPNService")

    def run_window(self, seconds, ms, cpu, stacks=False):
        args = SimpleNamespace(seconds=seconds, hot=5., stacks=stacks,
                               package="a.b", service="VPNService", interval=3600)
        output = io.StringIO()
        with patch.object(pc, "sample", side_effect=[sample(), sample(ms, cpu)]), \
                patch.object(pc.time, "sleep"), contextlib.redirect_stdout(output):
            code = pc.run(args)
        return code, json.loads(output.getvalue().splitlines()[-1])["core_hour_pass"]

    def test_strict_hour_only(self):
        self.assertEqual(self.run_window(3600, 3600000, 59999), (0, True))
        self.assertEqual(self.run_window(3600, 3600000, 60000), (1, False))
        self.assertEqual(self.run_window(3600, 3620000, 20000), (2, None))
        self.assertEqual(self.run_window(3600, 3600000, 1000, True), (0, None))
        self.assertEqual(self.run_window(60, 60000, 1000), (0, None))

    def test_no_negative_thread_time(self):
        a = sample()
        a["tasks"][0][2] = 22
        with self.assertRaises(ValueError):
            pc.compare(a, sample(100, 1))


if __name__ == "__main__":
    unittest.main()
