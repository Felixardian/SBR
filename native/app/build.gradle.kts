plugins {
    id("com.android.application") version "9.3.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10"
}

// Select the host ABI and data from the checked-out SBR revision. No Flutter SDK.
val host = rootProject.file("../app/src/main")
val bridge = tasks.register<Sync>("stageBridge") {
    from(host.resolve("java")) {
        include("com/sbr/box/core/*.kt", "io/nekohasekai/sfa/flutter/ExitDatabase.kt")
    }
    into(layout.buildDirectory.dir("generated/host"))
}
val atlas = tasks.register<Sync>("stageAtlas") {
    from(host.resolve("assets")) { include("geo/exit-geo.bin.gz") }
    from(rootProject.file("../ui/flutter_module/assets")) { include("earth.sbr") }
    into(layout.buildDirectory.dir("generated/atlas"))
}

android {
    namespace = "com.sbr.nativeapp"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.sbr.box.native"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 26
        targetSdk = 37
        versionName = "native.10"
        versionCode = 10
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        create("production") {
            storeFile = rootProject.file("../app/release.keystore")
            storePassword = System.getenv("KEYSTORE_PASS")
            keyAlias = System.getenv("ALIAS_NAME")
            keyPassword = System.getenv("ALIAS_PASS")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("production")
            // The reverse JNI ABI resolves names dynamically.
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true; aidl = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    sourceSets["main"].apply {
        kotlin.directories.add("build/generated/host")
        assets.directories.add("build/generated/atlas")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild") { dependsOn(bridge, atlas) }
val verifyNative = tasks.register("verifyNative") {
    val libs = file("src/main/jniLibs/arm64-v8a")
    doLast {
        for (lib in listOf("singbox_ffi", "sbr_jni", "sbtsnet", "iperf3")) {
            val so = libs.resolve("lib$lib.so")
            check(so.isFile && so.length() > 0) { "Missing $so. Build the pinned core and run bash native/tools/build-iperf3.sh first." }
        }
    }
}
tasks.configureEach { if (name.matches(Regex("package(Debug|Release)"))) dependsOn(verifyNative) }
dependencies {
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.animation:animation:1.11.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.4")
    implementation("io.github.kyant0:backdrop:2.0.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
