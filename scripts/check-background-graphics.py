"""Read one UI-process dumpsys meminfo from stdin. Never echo the raw dump."""
import re
import sys
import unittest


def measured_kib(text):
    rows = re.findall(r"^[ \t]*Graphics:[ \t]+([\d,]+)(?:[ \t]+[\d,]+)?[ \t]*\r?$", text, re.M)
    if len(rows) != 1 or not re.fullmatch(r"\d+|\d{1,3}(?:,\d{3})+", rows[0]):
        raise ValueError("Expected exactly one App Summary Graphics row")
    return int(rows[0].replace(",", ""))


class SampleTest(unittest.TestCase):
    def test_pss_column_including_zero(self):
        self.assertEqual(0, measured_kib(" Graphics: 0    180\r\n"))
        self.assertEqual(12345, measured_kib(" Graphics: 12,345\n"))

    def test_missing_or_ambiguous_never_passes(self):
        for sample in ("", "Graphics: n/a", "Graphics: 0\n Graphics: 0", "Graphics: 0,"):
            with self.assertRaises(ValueError):
                measured_kib(sample)


if __name__ == "__main__":
    if sys.argv[1:] == ["--test"]:
        unittest.main(argv=sys.argv[:1])
    try:
        pss = measured_kib(sys.stdin.read())
    except ValueError as error:
        sys.exit(str(error))
    print(f"Graphics PSS = {pss} KiB")
    sys.exit(int(pss != 0))
