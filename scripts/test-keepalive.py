"""Check wiring in addition to the recovery policy and settings widget tests."""
import pathlib
import unittest
import xml.etree.ElementTree as ET

MAIN = pathlib.Path(__file__).resolve().parents[1] / "app/src/main"
HOST = MAIN / "java/io/nekohasekai/sfa"


class KeepAlive(unittest.TestCase):
    def test_immediate_service_notification(self):
        source = (HOST / "bg/ServiceNotification.kt").read_text()
        self.assertTrue("setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)" in source)
        start = (HOST / "bg/BoxService.kt").read_text().split("internal fun onStartCommand(")[1]
        self.assertLess(start.index("notificationShow("), start.index("lifecycleQueue.enqueue"))

    def test_battery_guide_and_fallback(self):
        gateway = (HOST / "ui/AndroidPermissionGateway.kt").read_text()
        self.assertTrue("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS" in gateway)
        self.assertTrue("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in gateway)
        host = (HOST / "flutter/BoxHost.kt").read_text()
        self.assertEqual(host.count("Settings.batteryGuideShown = true"), 1)

    def test_boot_checks_persisted_intent_and_reports_failure(self):
        manifest = ET.parse(MAIN / "AndroidManifest.xml")
        name = "{http://schemas.android.com/apk/res/android}name"
        receiver = next(r for r in manifest.iter("receiver") if r.get(name).endswith(".BootReceiver"))
        self.assertIn("android.intent.action.BOOT_COMPLETED", [a.get(name) for a in receiver.iter("action")])
        source = (HOST / "bg/BootReceiver.kt").read_text()
        self.assertTrue("Settings.startedByUser" in source and "notifySkipped(context)" in source)
        self.assertTrue("BoxService.start(recovery = true)" in source)
        self.assertTrue("BoxService.start().join()" not in source)
        self.assertTrue("pendingResult.finish()" in source)


if __name__ == "__main__":
    unittest.main()
