# Corresponding source and build information

## Application source

The complete maintained application source is this repository:

- https://github.com/zeng133/PiliPlus-Native

The project is derived from PiliPlus (GPL-3.0):

- https://github.com/bggRGjQaUbCoE/PiliPlus

## Flutter player and media_kit source

The Android host embeds the Flutter module at `flutter_player/` using the Flutter Add-to-app AAR workflow.

Player dependencies are pinned to the versions and immutable source revisions in the original PiliPlus lockfile:

| Package | Version | Source revision |
|---|---:|---|
| media_kit | 1.1.11 | My-Responsitories/media-kit @ 73771ec38176be2d984a3049c28177bce23b54a0 |
| media_kit_libs_android_video | 1.3.7 | My-Responsitories/media-kit @ 73771ec38176be2d984a3049c28177bce23b54a0 |
| media_kit_libs_video | 1.0.5 | My-Responsitories/media-kit @ 73771ec38176be2d984a3049c28177bce23b54a0 |
| media_kit_native_event_loop | 1.0.9 | My-Responsitories/media-kit @ 73771ec38176be2d984a3049c28177bce23b54a0 |
| media_kit_video | 1.2.5 | bggRGjQaUbCoE/media-kit @ 85f0a69ea66b100882b27a3375c72e5155375343 |

Flutter version used by CI: 3.47.9.

The Android host no longer packages the separate `mpv-android-lib-android` AAR. The media_kit Android plugin supplies the single libmpv/FFmpeg native stack to avoid duplicate native library names.

## Native library source and license

The media_kit Android library packages libmpv and FFmpeg native binaries. Review the pinned upstream repositories and their license notices for the exact build components and applicable GPL/LGPL obligations. Generated AARs are build outputs and are not committed.
