# Xposed API is provided by the framework at runtime
-dontwarn de.robv.android.xposed.**

# Module entry points are loaded by name from the Xposed init list
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
-keep class * implements de.robv.android.xposed.IXposedHookZygoteInit { *; }
-keep class * implements de.robv.android.xposed.IXposedHookInitPackageResources { *; }

# System-process hooks and the shared config codec
-keep class dev.lunyx.veilguard.hook.** { *; }
-keep class dev.lunyx.veilguard.core.** { *; }

-keepattributes SourceFile,LineNumberTable
