# Flutter locates the generated plugin entry point by its class name.
-keep class io.flutter.plugins.GeneratedPluginRegistrant { *; }

# CameraX + ML Kit: both locate implementations reflectively
# (Camera2 provider via service loading, ML Kit component registrars via
# manifest metadata). R8 full-mode minification without these keeps
# produced a release-only camera bind NPE on real devices while debug
# worked. Keep them wholesale; size cost is acceptable.
-keep class androidx.camera.** { *; }
-keep interface androidx.camera.** { *; }
-dontwarn androidx.camera.**
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.internal.mlkit_**
# ML Kit / CameraX read generic signatures and annotations reflectively.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# Rust kernel JNI (hub): the kernel resolves the five
# SingBoxNative nativeHub* methods by mangled name, the
# HubReceiver.onMessage and PlatformCallbacks methods by
# name+signature on the concrete objects. Keep verbatim.
-keep class com.sbr.box.core.SingBoxNative { *; }
-keep class com.sbr.box.core.HubReceiver { *; }
-keep interface com.sbr.box.core.HubReceiver { *; }
-keep class * implements com.sbr.box.core.HubReceiver { *; }
-keep class com.sbr.box.core.PlatformCallbacks { *; }
-keep interface com.sbr.box.core.PlatformCallbacks { *; }
-keep class * implements com.sbr.box.core.PlatformCallbacks { *; }
