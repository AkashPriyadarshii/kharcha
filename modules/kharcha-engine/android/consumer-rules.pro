# Keep UniFFI + JNA + kharcha_core bindings intact in R8/ProGuard release builds
-keep class com.sun.jna.** { *; }
-keep interface com.sun.jna.** { *; }
-keep class * extends com.sun.jna.Structure {
    public <init>(...);
    <fields>;
    <methods>;
}
-keep class * implements com.sun.jna.Structure$ByValue { *; }
-keep class * implements com.sun.jna.Structure$ByReference { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * implements com.sun.jna.Library { *; }
-keepclassmembers class java.nio.Buffer {
    long address;
    int capacity;
}
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

-keep class uniffi.kharcha_core.** { *; }
-keep interface uniffi.kharcha_core.** { *; }
-keep class expo.modules.kharchaengine.** { *; }
