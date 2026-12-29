# R8 full obfuscation and optimization for Ex-TV release builds
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'
-overloadaggressively
-keepattributes *Annotation*,Signature

# Strip debug logs in release
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int d(...);
}

# Keep AndroidManifest entry points
-keep public class com.extv.player.MainActivity
-keep public class com.extv.player.PlayerActivity
-keepclassmembers class * extends android.app.Activity {
    public void *(android.view.View);
}

# Media3 / ExoPlayer & Leanback
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class androidx.leanback.** { *; }
-dontwarn androidx.leanback.**
