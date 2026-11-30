# DroidDock Companion ProGuard / R8 rules
-keepattributes SourceFile,LineNumberTable
-keep class org.json.** { *; }
-dontwarn org.json.**
-keep class com.google.zxing.** { *; }
-keep class com.droiddock.companion.service.** { *; }
-keep class com.droiddock.companion.ui.** { *; }
-keepclassmembers class * extends android.app.Service {
    public *;
}
-keepclassmembers class * extends android.service.quicksettings.TileService {
    public *;
}
