# AirPlayer

An AirPlay receiver for Android TV and Google TV: Screen Mirroring, videos handed over from apps (up to 4K), and music.

AirPlay is a trademark of Apple Inc. This project is not made, endorsed or supported by Apple.

## Build

Needs JDK 17, the Android SDK (platform 36), NDK 27.1.12297006 and CMake 3.22.1.

```bash
./gradlew :app:assembleDebug     # to try it on a TV
./gradlew :app:bundleRelease     # for Google Play, then store/sign-release.sh
```

## Licence

Copyright (C) 2026 the AirPlayer authors.

GNU General Public License v3; see [LICENSE](LICENSE). FairPlay support comes from
[UxPlay](https://github.com/FDH2/UxPlay), see
[NOTICE.md](airplay/fairplay/src/main/cpp/third_party/uxplay/NOTICE.md). The other licences are in
[licences.txt](app/src/main/assets/licences.txt).
