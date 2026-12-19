# PiliPlus-Native

Native Android implementation derived from [PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus).

- Main pages, search, account/login and video detail data remain Kotlin + Android Views.
- The video playback surface is an embedded Flutter module using the original PiliPlus media_kit fork.
- Flutter is embedded through FlutterFragment and generated Maven AARs; only the playback surface is Flutter-rendered.
- Build target ABI: `armeabi-v7a`.
- Minimum Android version: API 24 (Android 7.0).

## Build

Android CI installs Flutter 3.47.9, resolves the pinned media_kit dependencies in `flutter_player/`, builds the Flutter AARs, then packages the native Android host APK.

For a local build:

```sh
cd flutter_player
flutter pub get
flutter build aar
cd ..
gradle assembleDebug
```

The host Gradle build resolves generated AARs from `flutter_player/build/host/outputs/repo` and Flutter's Maven repository.

## Player implementation

The Dart player uses the same media_kit/media_kit_video versions and pinned upstream commits recorded in the original PiliPlus lockfile. This matters for Bilibili DASH: media_kit opens an EDL source with MPV's direct `loadfile` command rather than a temporary playlist-file `loadlist` path. Bilibili video/audio EDL URLs, HTTP headers, buffering options and playback state are bridged through a MethodChannel.

The Android danmaku Canvas is retained as a native overlay above the Flutter texture, while the rest of the application remains native.

## License

This project is derived from PiliPlus and is distributed under GNU GPL v3. See [LICENSE](LICENSE), [SOURCE_CODE.md](SOURCE_CODE.md), and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) before redistribution.
