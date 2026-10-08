# ProGuard / R8 Rules for Kharcha

# JNA Protection
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keepclassmembers class * extends com.sun.jna.Structure { public <fields>; }
-dontwarn com.sun.jna.**

# UniFFI Generated Bindings & Rust FFI
-keep class uniffi.** { *; }
-keep class com.kharcha.app.core.generated.uniffi.** { *; }
-keepclassmembers class * {
    native <methods>;
}

# Room SQLite runtime
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**
