# R8 rules for the release build. Keep this file conservative: it is only exercised by the
# signed release build in CI, not by the debug/test/lint builds used locally.

# kotlinx.serialization (https://github.com/Kotlin/kotlinx.serialization#android)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.watchcraft.android.**$$serializer { *; }
-keepclassmembers class org.watchcraft.android.** {
    *** Companion;
}
-keepclasseswithmembers class org.watchcraft.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Entry points declared in AndroidManifest.xml, and any WebView JS bridge the shell may add.
-keep class org.watchcraft.android.app.MainActivity { *; }
-keep class org.watchcraft.android.WatcherMessaging { *; }
-keep class org.watchcraft.android.WatcherBootReceiver { *; }
-keep class org.watchcraft.android.InstallResultReceiver { *; }
-keep class org.watchcraft.android.app.HubApp { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep line numbers for readable release crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
