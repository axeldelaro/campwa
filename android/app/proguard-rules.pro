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

# --- App Entry Points, Plugins & All App Classes ---
-keep class com.sentinelcam.app.** { *; }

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

# --- Kotlin Coroutines & ServiceLoader ---
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# --- Strip Verbose Debug Logs in Release Builds ---
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}
