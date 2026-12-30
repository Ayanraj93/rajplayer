# Keep only Manifest components & JNI native bridge so R8 obfuscates LaunchPassLock & AppSecurity
-keep class com.raj.rajplayer.MainActivity { *; }
-keep class com.raj.rajplayer.PlayerActivity { *; }
-keep class com.raj.rajplayer.PlayerLandscapeActivity { *; }
-keep class com.raj.rajplayer.PlayerPortraitActivity { *; }
-keep class com.raj.rajplayer.AudioActivity { *; }
-keep class com.raj.rajplayer.PlaybackService { *; }
-keep class com.raj.rajplayer.Mp3Native { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep Media3 reflection-loaded renderers and streaming factories
-keep class androidx.media3.decoder.av1.** { *; }
-keep class androidx.media3.exoplayer.hls.** { *; }
-keep class androidx.media3.exoplayer.dash.** { *; }
-keep class androidx.media3.exoplayer.rtsp.** { *; }

# Suppress compile-only annotation warnings during R8 shrinking
-dontwarn androidx.media3.**
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**
-dontwarn javax.annotation.**
-dontwarn com.google.j2objc.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# Keep Vosk & JNA for offline live auto-captions
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn org.vosk.**
-dontwarn com.sun.jna.**

# ML Kit Translate R8 rules
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class com.google.android.gms.internal.mlkit_translate.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_translate.**

# Google Mobile Ads (AdMob) R8 rules
-keep class com.google.android.gms.ads.** { *; }
-keep class com.google.android.ump.** { *; }
-dontwarn com.google.android.gms.ads.**
-dontwarn com.google.android.ump.**

# WorkManager, Startup & AdMob InitProvider rules for R8 Full Mode
-keep class androidx.work.** { *; }
-keep class androidx.startup.** { *; }
-keep class com.google.android.gms.ads.MobileAdsInitProvider { *; }
-keep class com.google.android.gms.ads.AdActivity { *; }
-keep class com.google.android.gms.ads.AdView { *; }
-dontwarn androidx.work.**
-dontwarn androidx.startup.**

# Keep Native JNI security bridge
-keep class com.raj.rajplayer.NativeSec { *; }
