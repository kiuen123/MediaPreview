# Preserve line numbers for readable crash stack traces (safe to enable with R8)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Android entry points referenced by manifest / system
-keep class com.example.mediapreview.data.LockedMediaDocumentsProvider { *; }
-keep class com.example.mediapreview.widget.GalleryWidgetProvider { *; }
-keep class com.example.mediapreview.ui.music.MusicPlaybackService { *; }

# Media3 / ExoPlayer reflection safety
-dontwarn androidx.media3.**
-keepclassmembers class androidx.media3.** { *; }

# Coil 3
-dontwarn coil3.**