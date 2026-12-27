# Keep Shevery/Shizuku UserService, provider, and AIDL classes
-keep class com.mnnbridge.app.shizuku.MnnShellUserService { *; }
-keep class com.mnnbridge.app.shizuku.SheveryBinderProvider { *; }
-keep class com.mnnbridge.app.shizuku.IMnnShellService** { *; }
-keep class com.mnnbridge.app.shizuku.ITransferCallback** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
