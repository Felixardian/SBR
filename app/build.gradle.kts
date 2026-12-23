import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

fun getProps(propName: String): String {
    System.getenv(propName)?.let { return it }
    System.getenv("LOCAL_PROPERTIES")?.let { encoded ->
        val props = Properties()
        props.load(ByteArrayInputStream(Base64.getDecoder().decode(encoded)))
        props.getProperty(propName)?.let { return it }
    }
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) {
        val props = Properties()
        props.load(FileInputStream(propsFile))
        props.getProperty(propName)?.let { return it }
    }
    return ""
}

fun getVersionProps(propName: String): String {
    val propsFile = rootProject.file("version.properties")
    if (propsFile.exists()) {
        val props = Properties()
        props.load(FileInputStream(propsFile))
        props.getProperty(propName)?.let { return it }
    }
    return ""
}

android {
    namespace = "com.sbr.box"
    compileSdk = 37
    compileSdkMinor = 2
    ndkVersion = "28.0.13004108"
    System.getenv("ANDROID_NDK_HOME")?.let { ndkPath = it }

    ksp {
        arg("room.incremental", "true")
        arg("room.schemaLocation", "${projectDir}/schemas")
    }

    defaultConfig {
        applicationId = "com.sbr.box.rusttest"
        minSdk = 24
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = getVersionProps("VERSION_CODE").toInt()
        versionName = getVersionProps("VERSION_NAME")
        base.archivesName.set("SingboxR-${versionName}")
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.keystore")
            storePassword = getProps("KEYSTORE_PASS")
            keyAlias = getProps("ALIAS_NAME")
            keyPassword = getProps("ALIAS_PASS")
        }
    }

    buildTypes {
        debug {
            if (getProps("KEYSTORE_PASS").isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
            vcsInfo.include = false
        }
    }

    dependenciesInfo { includeInApk = false }

    flavorDimensions += "vendor"
    productFlavors {
        create("play")
        create("other")
    }

    splits {
        abi {
            val arm64Only = providers.gradleProperty("arm64Only").orNull.toBoolean()
            isEnable = true
            isUniversalApk = !arm64Only
            reset()
            if (arm64Only) include("arm64-v8a") else include("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    androidResources { generateLocaleConfig = true }
    buildFeatures {
        aidl = true
        buildConfig = true
        compose = true
    }
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { fatal += "NewApi" }
}

dependencies {
    implementation(project(":flutter"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // Rust test package: libbox.aar (Go) replaced by the Kotlin shim in
    // io.nekohasekai.libbox + libsingbox_ffi.so in jniLibs (built by CI
    // from the private sing-box-rust repo). No gomobile artifact.

    // Compose + Miuix (pinned; experimental API). 0.9.5-rc02 is the
    // last release with miuix-icons (removed in rc03) and the first
    // line with official miuix-glass GlassTopAppBar + miuix-squircle.
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-icons-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-material-android:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-squircle-android:0.9.5-rc02")

    val lifecycleVersion = "2.11.0"
    val roomVersion = "2.8.4"
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // CameraX (QR scanner preview + analysis); 1.7.0 is the current stable and
    // matches compileSdk 37 / AGP 9.3.1 / Kotlin 2.4.10. Keep all four aligned.
    val cameraxVersion = "1.7.0"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("com.android.tools.smali:smali-dexlib2:3.0.9") {
        exclude(group = "com.google.guava", module = "guava")
    }
    implementation("com.google.guava:guava:33.6.0-android")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:$lifecycleVersion")
    implementation("androidx.lifecycle:lifecycle-process:$lifecycleVersion")
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("com.google.android.material:material:1.14.0")
    ksp("androidx.room:room-compiler:$roomVersion")

    val shizukuVersion = "13.1.5"
    implementation("dev.rikka.shizuku:api:$shizukuVersion")
    implementation("dev.rikka.shizuku:provider:$shizukuVersion")

    val libsuVersion = "6.0.0"
    implementation("com.github.topjohnwu.libsu:core:$libsuVersion")
    implementation("com.github.topjohnwu.libsu:service:$libsuVersion")

    implementation("androidx.activity:activity-ktx:1.13.0")
    testImplementation("junit:junit:4.13.2")
    // HubClient unit tests run on the JVM; Android's org.json is a stub there.
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.work:work-testing:2.11.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// ui-test-junit4 locks concurrent-futures 1.1.0 while work-testing needs
// 1.2.0; force the newer one for androidTest configurations only.
configurations.matching { it.name.contains("AndroidTest") }.configureEach {
    resolutionStrategy.force(
        "androidx.concurrent:concurrent-futures:1.2.0",
        "androidx.concurrent:concurrent-futures-ktx:1.2.0",
    )
}
