# kharcha-core is loaded via UniFFI/JNA.
-keep class uniffi.kharcha_core.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { public <fields>; }
-dontwarn java.awt.**
