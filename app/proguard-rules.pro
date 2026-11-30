# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Media3 DefaultRenderersFactory loads FfmpegAudioRenderer via reflection and JNI
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keepclasseswithmembernames class androidx.media3.decoder.ffmpeg.** {
    native <methods>;
}
-dontwarn androidx.media3.decoder.ffmpeg.**

# libtorrent4j (SWIG / JNI native bindings and callbacks)
-keep class org.libtorrent4j.** { *; }
-keepclasseswithmembernames class org.libtorrent4j.** {
    native <methods>;
}
-dontwarn org.libtorrent4j.**


