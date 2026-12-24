// Tiny standalone traffic-source app for the emulator interop
// harness. It must be a separate package/uid from the VPN app:
// the VPN app excludes itself, adb shell sockets are routed
// around the VPN by Android, and instrumentation runs with the
// target app's uid (also excluded). A real second app is the
// only faithful "other app through the TUN" probe.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.sbr.interop.fetch"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sbr.interop.fetch"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
}
