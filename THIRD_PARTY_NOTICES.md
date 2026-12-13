# Third-party notices

This project is derived from [PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus), which is licensed under **GNU GPL v3.0**. The project-level license is in [LICENSE](LICENSE). Upstream notices and attributions must be preserved when redistributing modified source or binaries.

## Direct Android dependencies

| Component | Version | License |
|---|---:|---|
| OkHttp | 4.12.0 | Apache-2.0 |
| ZXing Core | 3.5.3 | Apache-2.0 |
| AndroidX RecyclerView | 1.3.2 | Apache-2.0 |
| AndroidX ViewPager2 | 1.1.0 | Apache-2.0 |
| AndroidX SwipeRefreshLayout | 1.1.0 | Apache-2.0 |
| kotlinx-coroutines-android | 1.10.2 | Apache-2.0 |
| AndroidX Fragment KTX | 1.8.6 | Apache-2.0 |
| Flutter Engine / embedding | 3.47.9 | BSD-3-Clause |
| Kotlin standard library | 2.3.0 (transitive) | Apache-2.0 |

The Apache-2.0 license text is included at [licenses/Apache-2.0.txt](licenses/Apache-2.0.txt).

## Flutter media_kit player and bundled native components

The player uses the original PiliPlus media_kit fork. The Dart wrapper and video widget packages are MIT-licensed; the Android native libraries bundled by `media_kit_libs_android_video` include libmpv and FFmpeg and retain their own upstream licenses. Exact source revisions are listed in [SOURCE_CODE.md](SOURCE_CODE.md).

The former `io.github.aryan447:mpv-android-lib-android` dependency has been removed. Only the media_kit-provided libmpv/FFmpeg stack is packaged.

## Previous MPV Android dependency (historical reference)

The application depends on:

- `io.github.aryan447:mpv-android-lib-android:0.1.1`
- Upstream source: [Aryan447/mpv-android, tag 0.1.1](https://github.com/Aryan447/mpv-android/tree/0.1.1)
- Tag commit: `aa87c1052d95ce87531d8c494f75f1584c93b780`

The Kotlin/JNI wrapper project is MIT-licensed. Its MIT text is included at [licenses/MIT-mpv-android.txt](licenses/MIT-mpv-android.txt). **The wrapper's MIT license does not relicense the native libraries bundled in its AAR.**

The upstream `docs/licenses.html` for this MPV Android build identifies these bundled components and licenses:

| Native component | License stated by upstream |
|---|---|
| libmpv | GPL-2.0-or-later (depends on build options) |
| FFmpeg | GPL-3.0-or-later (depends on build options) |
| Mbed TLS | Apache-2.0 or GPL-2.0-or-later |
| dav1d | BSD-2-Clause |
| libxml2 | MIT |
| fontconfig | HPND |
| FreeType | FTL or GPL-2.0-or-later |
| FriBidi | LGPL-2.1-or-later |
| HarfBuzz | MIT |
| libunibreak | Zlib |
| libass | ISC |
| Lua | MIT |
| libplacebo | LGPL-2.1-or-later |
| curl | MIT |

The upstream MPV Android project states that its whole application is GPL-3.0-or-later. This project is itself derived from GPL-3.0 PiliPlus; see the project [LICENSE](LICENSE).

### Native dependency versions in the 0.1.1 build scripts

The 0.1.1 source tag's `buildscripts/include/depinfo.sh` records:

- FFmpeg CI tag: `n9.0.2`
- Mbed TLS 3.6.7
- FreeType 2.15.0
- FriBidi 1.0.17
- HarfBuzz 15.0.0
- libunibreak 8.0
- libxml2 2.15.4
- fontconfig 2.18.3
- Lua 5.2.4
- nghttp2 1.70.0
- curl 8.23.0
- Rubber Band 4.0.0

The same build scripts clone dav1d, libass, libplacebo and mpv from their default branches with shallow clones rather than pinning immutable commit IDs. Therefore, the tag and version list alone do **not** identify the exact source revisions used to produce every native binary in the released AAR. See [SOURCE_CODE.md](SOURCE_CODE.md) before making a public binary release.

### Upstream license/source references

- [mpv license](https://github.com/mpv-player/mpv/blob/master/COPYING)
- [FFmpeg GPLv3 terms](https://github.com/FFmpeg/FFmpeg/blob/master/COPYING.GPLv3)
- [dav1d license](https://code.videolan.org/videolan/dav1d/-/blob/master/COPYING)
- [libxml2 notices](https://gitlab.gnome.org/GNOME/libxml2/-/blob/master/Copyright)
- [fontconfig license](https://gitlab.freedesktop.org/fontconfig/fontconfig/-/blob/main/COPYING)
- [FreeType FTL](https://gitlab.freedesktop.org/freetype/freetype/-/blob/master/docs/FTL.TXT)
- [FriBidi license](https://github.com/fribidi/fribidi/blob/master/COPYING)
- [HarfBuzz license](https://github.com/harfbuzz/harfbuzz/blob/main/COPYING)
- [libunibreak license](https://github.com/adah1972/libunibreak/blob/master/COPYING)
- [libass license](https://github.com/libass/libass/blob/master/COPYING)
- [Lua license](https://www.lua.org/license.html)
- [libplacebo license](https://github.com/haasn/libplacebo/blob/master/COPYING)
- [curl license](https://curl.se/docs/copyright.html)
- [Mbed TLS license](https://github.com/Mbed-TLS/mbedtls/blob/development/LICENSE)

This notice is informational and is not a substitute for reviewing the actual license files and build configuration shipped with each binary.
