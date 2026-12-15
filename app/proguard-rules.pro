# Keep rules will be added when networking and media dependencies are introduced.

# These Flutter plugins are loaded explicitly by class name into the cached engine.
-keep class com.alexmercerind.media_kit_video.MediaKitVideoPlugin { *; }
-keep class com.alexmercerind.media_kit_libs_android_video.MediaKitLibsAndroidVideoPlugin { *; }
-keep class com.alexmercerind.mediakitandroidhelper.MediaKitAndroidHelper { *; }

# FlutterEngine resolves the module's generated registrant reflectively.
-keep class io.flutter.plugins.GeneratedPluginRegistrant { *; }
-keep class com.zeng133.piliplus_player.GeneratedPluginRegistrant { *; }
