# Keep Shizuku UserService and AIDL classes
-keep class com.mnnbridge.app.shizuku.MnnShellUserService { *; }
-keep class com.mnnbridge.app.shizuku.IMnnShellService** { *; }
-keep class com.mnnbridge.app.shizuku.ITransferCallback** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
