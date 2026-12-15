<p align="center">
  <img src="assets/PixelPlayerOSS.svg" alt="PixelPlayerOSS icon" height="220"/>
</p>

<h1 align="center">PixelPlayerOSS</h1>

<p align="center">
  A free, offline-first Android music player with a Material 3 interface and optional self-hosted streaming.
</p>

<p align="center">
  <a href="https://github.com/PixelPlayerHQ/PixelPlayerOSS/releases/latest">
    <img src="https://img.shields.io/github/v/release/PixelPlayerHQ/PixelPlayerOSS?include_prereleases&logo=github&style=for-the-badge&label=Latest%20Release" alt="Latest release">
  </a>
  <a href="https://f-droid.org/packages/com.lostf1sh.pixelplayeross/">
    <img src="https://img.shields.io/f-droid/v/com.lostf1sh.pixelplayeross?logo=fdroid&style=for-the-badge&label=F-Droid" alt="F-Droid version">
  </a>
  <a href="https://github.com/PixelPlayerHQ/PixelPlayerOSS/releases">
    <img src="https://img.shields.io/github/downloads/PixelPlayerHQ/PixelPlayerOSS/total?logo=github&style=for-the-badge" alt="Total downloads">
  </a>
  <a href="https://github.com/sponsors/lostf1sh">
    <img src="https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor on GitHub Sponsors">
  </a>
  <img src="https://img.shields.io/badge/Android-8%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8+">
  <img src="https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge" alt="GPLv3 license">
</p>

<p align="center">
  <img src="assets/screenshot1.jpeg" alt="Home screen" width="205"/>
  <img src="assets/screenshot2.jpeg" alt="Now playing screen" width="205"/>
  <img src="assets/screenshot3.jpeg" alt="Library screen" width="205"/>
  <img src="assets/screenshot4.jpeg" alt="Lyrics screen" width="205"/>
</p>

## About

PixelPlayerOSS plays the music already on your phone and, if you want, music from your own Navidrome/Subsonic or Jellyfin server. It works fully offline by default. Every online lookup is opt-in.

- **Package name:** `com.lostf1sh.pixelplayeross`
- **Supported Android versions:** 8.0 and newer (API 26+)
- **Maintainer:** [@lostf1sh](https://github.com/lostf1sh)

### FOSS by design

The app deliberately leaves out proprietary and cloud-locked integrations: Telegram, NetEase, QQ Music, Google Drive, Gemini, Cast, Wear OS, Play Store billing, Firebase, Crashlytics and Google Play Services runtime dependencies. Cloud playback is limited to self-hosted servers.

## Features

| Area | Highlights |
| --- | --- |
| Playback | Media3 engine, FFmpeg decoding, gapless playback, crossfade, custom transitions, queue controls, shuffle, repeat, sleep timer, playing files opened from other apps |
| Library | Local scanning (MP3, FLAC, AAC, OGG, WAV, M4A), albums, artists, genres, folders, favorites, playlists, listening stats, metadata editing |
| Self-hosted | Navidrome/Subsonic and Jellyfin: login, sync, streaming, artwork, app-private offline downloads |
| Lyrics | Embedded lyrics, local `.lrc` files, import and editing, optional LRCLIB lookup |
| Artwork | Local artwork, palette extraction from album art, optional Deezer artist images |
| Metadata | On-demand MusicBrainz matching for recording, release and artist identifiers |
| Interface | Jetpack Compose, Material 3, dynamic color, light and dark themes, Glance widgets |
| Backup | Preferences, playlists, favorites, lyrics, stats and app state |

## Online services

| Service | Purpose | Default |
| --- | --- | --- |
| Navidrome/Subsonic | Library sync, streaming, offline downloads | Needs your login |
| Jellyfin | Library sync, streaming, offline downloads | Needs your login |
| MusicBrainz | Metadata matching and identifier enrichment | Only when you run the lookup on a track |
| LRCLIB | Online lyrics when none are found locally | Off |
| Deezer | Missing artist artwork, cached locally | Off |

Turn LRCLIB and Deezer on during first-run setup or later in `Settings > Music Management > Optional online services`.

## Install

<a href="https://f-droid.org/packages/com.lostf1sh.pixelplayeross/">
  <img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="80">
</a>

| Source | Notes |
| --- | --- |
| [F-Droid](https://f-droid.org/packages/com.lostf1sh.pixelplayeross/) | Built and signed by F-Droid, so new versions can arrive later than on GitHub |
| [GitHub releases](https://github.com/PixelPlayerHQ/PixelPlayerOSS/releases) | Stable releases are planned weekly, once `main` passes the release checklist |
| Obtainium | Use the app id `com.lostf1sh.pixelplayeross` |

F-Droid and GitHub APKs are signed with different keys. Switching between them means uninstalling and reinstalling.

### Alpha builds

Every merge into `main` publishes a pre-release tagged like `v0.3.0-alpha.N`. These builds are for testing and can be rough.

- Download the APK that matches your device from the release assets. `arm64-v8a` fits most modern phones, `armeabi-v7a` is for older 32-bit devices.
- Alpha builds use a dedicated CI key. They update over each other, but moving between alpha and stable or F-Droid requires a reinstall.
- In Obtainium, enable "Include prereleases" to receive them automatically.

## Android 8 to 10

The app runs on Android 8 and newer. Android 11+ uses the original code paths, and the compatibility code for older versions is kept behind version checks. A few behaviors differ on older systems:

| Android version | Difference |
| --- | --- |
| 8 to 9 | Tag edits write the file directly and need the storage permission requested at startup. Opening a single file does not queue the other songs in its folder |
| 10 | Editing a song owned by another app asks for your consent per song. In a batch edit you are asked again for each song that needs it |
| 8 to 10 | Genre and album artist are not read from MediaStore (the columns exist from Android 11). They are taken from the file's tags when it is rescanned |

## Build from source

Requirements:

| Tool | Version |
| --- | --- |
| JDK | 21 |
| Android SDK | compile and target 37 |
| Device or emulator | Android 8+ (API 26+) |

```sh
git clone https://github.com/PixelPlayerHQ/PixelPlayerOSS.git
cd PixelPlayerOSS
```

The commands below assume `JAVA_HOME` points to JDK 21, for example `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk`.

```sh
# Debug APK (split per ABI)
./gradlew :app:assembleDebug

# One universal debug APK for local installs
./gradlew :app:assembleDebug -Ppixelplayer.enableAbiSplits=false

# Universal unsigned release APK, as used for F-Droid verification
./gradlew :app:assembleRelease -Ppixelplayer.enableAbiSplits=false -Ppixelplayer.disableReleaseSigning=true

# Unit tests
./gradlew :app:testDebugUnitTest

# Baseline profile (needs a connected device or emulator)
./gradlew :baselineprofile:generateBaselineProfile
```

## Project structure

```text
app/src/main/java/com/lostf1sh/pixelplayeross/
  data/            Room, repositories, preferences, services, workers
  di/              Hilt modules and qualifiers
  presentation/    Compose screens, components, navigation, ViewModels
  ui/              Theme and Glance widgets
  utils/           Shared utilities

baselineprofile/   Macrobenchmark and baseline profile generation
```

## Tech stack

| Area | Technology |
| --- | --- |
| Language | Kotlin |
| UI | Jetpack Compose, Material 3 |
| Playback | AndroidX Media3, ExoPlayer, FFmpeg |
| Data | Room, DataStore |
| Dependency injection | Hilt |
| Background work | WorkManager |
| Networking | Retrofit, OkHttp |
| Images | Coil |
| Tags | TagLib |

## Contributing

Contributions are welcome. Open an issue or a pull request with a focused change, and include build and test results when you can. Useful local checks:

```sh
./gradlew :app:compileDebugKotlin
./gradlew :app:lintDebug
./gradlew :app:testDebugUnitTest
```

If a change touches behavior that differs between Android versions, test it on an Android 10 device or emulator as well as a current one, and put legacy-only code behind the `isLegacyAndroid` or `isAndroid10` checks in `utils/LegacyAndroid.kt`.

More documents:

- [Release process](docs/RELEASE.md)
- [F-Droid notes](docs/FDROID.md) (listing metadata is in `fastlane/metadata/android/en-US`)
- [Privacy policy](PRIVACY.md)
- [Security policy](SECURITY.md)

## Support

If PixelPlayerOSS is useful to you, you can support its development through [GitHub Sponsors](https://github.com/sponsors/lostf1sh).

## License

PixelPlayerOSS is licensed under the [GNU General Public License v3.0](LICENSE) (`SPDX-License-Identifier: GPL-3.0-or-later`).

```
PixelPlayerOSS
Copyright (C) 2026 Theo Vilardo

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
```

Distributed APKs include third-party components under their own licenses. In particular, the optional FFmpeg decoder dependency `org.jellyfin.media3:media3-ffmpeg-decoder` is GPL-3.0. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

<p align="center">
  Maintained by <a href="https://github.com/lostf1sh">lostf1sh</a><br>
  Logo designed by <a href="https://github.com/NPSummers">Aureal</a>
</p>
