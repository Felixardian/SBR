"""Regression guards for runtime queues whose owners depend on Android services."""
import unittest
from pathlib import Path

BASE = Path(__file__).resolve().parents[1] / "app/src/main/java"
SFA = BASE / "io/nekohasekai/sfa"


class RuntimeBounds(unittest.TestCase):
    def test_no_unbounded_dispatch(self):
        for path in [SFA / "bg/BoxService.kt", SFA / "bg/ServiceBinder.kt",
                     BASE / "io/nekohasekai/libbox/RustCore.kt"]:
            with self.subTest(path=path.name):
                source = path.read_text()
                self.assertFalse("Channel.UNLIMITED" in source, path.name)
                self.assertFalse("newSingleThreadExecutor" in source, path.name)

    def test_admission_and_backlog_limits(self):
        for file, guard in [
            ("flutter/FlutterRootEngine", "offerImport"),
            ("flutter/FlutterReadOnlyBridge", "offerImport"),
            ("flutter/BoxIntentState", "MAX_INPUTS"),
            ("bg/TrafficLedger", "PendingTraffic"),
            ("vendor/SystemServiceHelperCompat", "MAX_SERVICES"),
            ("bg/BoxService", "MAX_RELOADS"),
            ("../libbox/CommandServer", "pendingRetry?.cancel(false)"),
            ("../../../com/sbr/box/core/HubClient", "MAX_PENDING"),
        ]:
            with self.subTest(file=file):
                self.assertTrue(guard in (SFA / (file + ".kt")).read_text(), file)


if __name__ == "__main__":
    unittest.main()
