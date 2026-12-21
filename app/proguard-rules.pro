# DeskBot ProGuard / R8 rules for Release builds
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# MediaPipe Graph.<clinit> uses Flogger FluentLogger.forEnclosingClass(), which
# inspects JVM stack frames by exact class name; R8 obfuscation/inlining breaks it.
-keep class com.google.common.flogger.** { *; }
-keepclassmembers class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**
-dontwarn dalvik.system.VMStack

-keep class com.google.protobuf.** { *; }
-dontwarn com.google.protobuf.**

-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn java.lang.instrument.**
-keep class com.deskbot.app.devicecontrol.SparkAccessibilityService { *; }
-keep class com.deskbot.app.overlay.SparkLiveService { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
