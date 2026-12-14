# ==============================================================================
# AdminHub v61.0.0 — Safe R8 / ProGuard Shrinking & Obfuscation Rules
# ==============================================================================

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- Capacitor Core & Reflective Plugin Bridge (CRITICAL) ---
-keep class com.getcapacitor.** { *; }
-keep class org.apache.cordova.** { *; }
-dontwarn com.getcapacitor.**
-dontwarn org.apache.cordova.**

-keep @com.getcapacitor.annotation.CapacitorPlugin class * { *; }
-keepclassmembers class * {
    @com.getcapacitor.PluginMethod <methods>;
    @com.getcapacitor.annotation.PermissionCallback <methods>;
    @com.getcapacitor.annotation.ActivityCallback <methods>;
    @android.webkit.JavascriptInterface <methods>;
}

# --- App Entry Points, Plugins & AndroidManifest Components ---
-keep class com.sentinelcam.app.MainActivity { *; }
-keep class com.sentinelcam.app.SentinelApplication { *; }
-keep class com.sentinelcam.app.plugin.** { *; }
-keep class com.sentinelcam.app.service.** { *; }
-keep class com.sentinelcam.app.receiver.** { *; }
-keep class com.sentinelcam.app.control.** { *; }
-keep class com.sentinelcam.app.vpn.** { *; }
-keep class com.sentinelcam.app.selfcontrol.** { *; }

# --- Native Hardware WebRTC JNI (libjingle_peerconnection_so.so) ---
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# --- OkHttp / Okio TLS WebSocket Engine ---
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- Kotlin Coroutines & Standard Library ---
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# --- Strip Verbose Debug Logs in Release Builds ---
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}
