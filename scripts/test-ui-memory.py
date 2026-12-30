"""Synthetic dumps only. Never invoke adb from these tests."""
import unittest
from io import StringIO
from unittest.mock import patch

import sample_ui_memory as sampler


class MemoryTest(unittest.TestCase):
    sample = (
        "App Summary\r\n Graphics: 409,600 10\r\n"
        " TOTAL PSS: 608,256 TOTAL RSS: 309,760 TOTAL SWAP PSS: 512\r\n"
    )

    def test_columns_and_swap_label(self):
        self.assertEqual(sampler.read_summary(self.sample), (608256, 309760, 409600, 198656, 512, None))
        plain = self.sample.replace("SWAP PSS", "SWAP").replace("409,600 10", "0")
        self.assertEqual(sampler.read_summary(plain), (608256, 309760, 0, 608256, None, 512))

    def test_never_guess_missing_duplicate_or_invalid_data(self):
        for value in ("", self.sample * 2, self.sample.replace("409,600", "409,6"),
                      self.sample.replace("409,600", "888888"),
                      self.sample.replace("TOTAL RSS", "missing")):
            with self.assertRaises(ValueError):
                sampler.read_summary(value)

    @patch.object(sampler, "adb")
    def test_two_minutes_use_one_ui_process(self, adb):
        def reply(*args):
            self.assertIn(args, [("pidof", "com.sbr.box.rusttest"), ("dumpsys", "meminfo", "42")])
            return "42" if args[0] == "pidof" else self.sample
        adb.side_effect = reply
        output = StringIO()
        with patch.object(sampler.time, "sleep"), patch.object(sampler.time, "monotonic", return_value=0):
            sampler.collect(output)
        lines = output.getvalue().splitlines()
        self.assertEqual(len(lines), 14)
        self.assertEqual([int(line.split(",")[0]) for line in lines[1:]], list(range(0,121,10)))
        self.assertNotIn("App Summary", output.getvalue())

    @patch.object(sampler, "adb")
    def test_abort_on_restart_or_multiple_pids(self, adb):
        for replies in (["42", self.sample, "43"], ["42 43"]):
            adb.side_effect = replies
            with self.assertRaises(ValueError):
                sampler.collect(StringIO())


if __name__ == "__main__":
    unittest.main()
