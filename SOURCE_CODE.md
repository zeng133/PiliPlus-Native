# Corresponding source and build information

## Application source

The complete source maintained for this Android application is this repository:

- https://github.com/zeng133/PiliPlus-Native

The project is derived from PiliPlus (GPL-3.0):

- https://github.com/bggRGjQaUbCoE/PiliPlus

## MPV Android library source

The app currently consumes:

- Maven coordinate: `io.github.aryan447:mpv-android-lib-android:0.1.1`
- Upstream source tag: https://github.com/Aryan447/mpv-android/tree/0.1.1
- Tag commit: `aa87c1052d95ce87531d8c494f75f1584c93b780`
- Upstream native build guide: https://github.com/Aryan447/mpv-android/blob/0.1.1/buildscripts/README.md

The upstream source tag contains the JNI/Kotlin wrapper and scripts used to build the native parts. The app's MPV/FFmpeg-derived binary is distributed inside the AAR dependency, not built from this app repository's Kotlin source alone.

## Important reproducibility limitation

The 0.1.1 build scripts pin several third-party versions and use FFmpeg tag `n9.0.2`, but they shallow-clone dav1d, libass, libplacebo and mpv from moving default branches. The released AAR does not, in the material reviewed for this repository, provide a manifest of those exact source commit IDs.

Consequently, this repository currently records the upstream source location and the pinned versions visible in the 0.1.1 build scripts, but it does **not** claim that these alone are a complete, byte-for-byte corresponding-source package for every native object in the AAR.

Before redistributing a public APK containing that AAR, the release process should do one of the following:

1. Rebuild the native AAR from source after pinning every cloned dependency to immutable commit IDs, preserve all patches and build scripts, and publish that complete source bundle alongside the APK; or
2. Obtain from the AAR distributor the exact source revisions, patches and build configuration used for the released binary, and provide those materials to recipients under the applicable GPL/LGPL terms.

For a GPL-covered binary distribution, make the corresponding source available in the manner required by the applicable GPL version. Do not treat a link to a moving `master` branch as proof that the exact corresponding source has been supplied.
