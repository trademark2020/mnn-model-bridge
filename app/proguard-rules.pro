# Keep Conscrypt native/provider reflection classes
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**

# Keep libadb-android & spake2 reflection/native bindings
-keep class io.github.muntashirakon.adb.** { *; }
-keep class io.github.muntashirakon.crypto.spake2.** { *; }
-dontwarn io.github.muntashirakon.adb.**

# Let R8 tree-shake unused BouncyCastle classes; keep -dontwarn for optional refs
-dontwarn org.bouncycastle.**

# Keep JNI native method names
-keepclasseswithmembernames class * {
    native <methods>;
}
