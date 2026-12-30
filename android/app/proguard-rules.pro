# Keep JNA & UniFFI classes across R8 shrinking
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class uniffi.kitetorrent_core.** { *; }
# Keep rustls-platform-verifier Android callback class and JNI init hook
-keep class org.rustls.platformverifier.** { *; }
-keep class dev.thelinuxdev.kitetorrent.NativeTls { *; }
# JNA bundles desktop AWT helpers unused on Android
-dontwarn java.awt.**
