"""Cross-process trim wiring. JVM tests cover queue semantics."""
import pathlib
import unittest

JAVA = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/java"
APP = JAVA / "io/nekohasekai/sfa"


class PressureWiring(unittest.TestCase):
    def test_application_handles_pressure_without_activity(self):
        source = (APP / "Application.kt").read_text()
        self.assertTrue("override fun onTrimMemory(" in source and "override fun onLowMemory()" in source)
        self.assertTrue("pressure.offer(80)" in source)
        self.assertTrue("if (isCoreProcess)" in source and "CoreIpcClient.isBound" in source)
        self.assertTrue("activeServer?.trimMemory(" in source)
        self.assertTrue('execute("trimMemory"' in source)

    def test_core_dispatches_only_a_graded_trim(self):
        server = (APP / "bg/CoreIpcServer.kt").read_text()
        native = (JAVA / "com/sbr/box/core/SingBoxNative.kt").read_text()
        self.assertTrue('"trimMemory" ->' in server)
        self.assertTrue('callVoid("service.trimMemory", serviceParams(handle).put("level", level))' in native)
        command = (APP.parent / "libbox/CommandServer.kt").read_text()
        trim = command.split("fun trimMemory(")[1].split("\n    }")[0]
        self.assertTrue("synchronized(startLock)" in trim)
        self.assertTrue("running" in trim and "nativeTrimMemory" in trim)
        self.assertFalse("clearMemoryCaches" in trim or "clearLogs" in trim)


if __name__ == "__main__":
    unittest.main()
