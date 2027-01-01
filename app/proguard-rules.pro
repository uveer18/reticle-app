# Preserve Chaquopy embedded Python runtime and Java/Kotlin reflection hooks
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# Preserve Kotlin<->Python bridge interfaces, callbacks, and data containers
-keep class com.reticle.app.bridge.** { *; }
-keep interface com.reticle.app.bridge.** { *; }

# Preserve Callable implementations passed into Python camera_settings.controls_json
-keepclassmembers class * implements java.util.concurrent.Callable {
    public java.lang.Object call();
}

# Preserve generic signatures, inner class metadata, and exceptions for JNI/Chaquopy & coroutines
-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions

# Honor explicit @Keep annotations
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
