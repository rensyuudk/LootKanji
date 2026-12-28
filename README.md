# LootKanji

A lightweight, native Android floating OCR overlay designed for Japanese language learners to look up unfamiliar Kanji readings (Furigana) and meanings directly while playing games.

## Features

- **Floating Screen Overlay**: Stays accessible over any running game or app using Android `WindowManager`.
- **Instant Screen Capture**: Captures targeted on-screen text seamlessly via `MediaProjection`.
- **Offline Japanese OCR**: Extracts Japanese text locally with low latency powered by Google ML Kit Text Recognition (Japanese).
- **Morphological Analysis & Furigana**: Tokenizes sentences into individual words and generates accurate Furigana readings using Kuromoji.
- **Contextual Lookup & Translation**: Displays word-by-word readings alongside definitions and automated translations.

## Changelog

### v0.2.0

- Redesigned the main screen with the "Loot & Quest" look: indigo–gold palette, a gradient hero card with the overlay permission status pill, a gold **Mulai Scan** button, and a round **Cek Update** icon button in the header.
- Shrunk the floating overlay button to 48dp with a gold pulse ring so it blocks less of the screen.
- Improved the OCR selection overlay: clearer gesture hints, a prominent **Ambil Area** button, and refined crop handles.
- Polished the result card: cream Japanese text block, language chip, close button, per-word vocabulary chips (furigana above the kanji and the translation on the right), and a draggable header.
- Added **Statistik Belajar**: Total Scan, Pengulangan, Kata Hari ini, and Kata Unik, stored locally and updated after each scan.
- Bumped the app to `versionCode 10` / `versionName 0.2.0`.

### v0.1.8

- Added an in-app update checker that queries the latest GitHub Release on launch (throttled to once per 24 hours) and via a manual **Cek Update** button.
- When a newer version is published, the app shows a dialog with the release notes and can download the APK via `DownloadManager`, verify its SHA-256 digest against the GitHub asset digest, and launch the package installer directly.
- Handles the Android 8+ "Install unknown apps" permission flow and falls back to opening the download link in a browser if needed.
- Bumped the app to `versionCode 9` / `versionName 0.1.8`.
- Note: update notifications work from v0.1.8 onward; v0.1.7 and older do not contain the update checker.

### v0.1.7

- Fixed the OCR selection overlay ghosting/stacking that still appeared after canceling and reopening the selector quickly.
- Screen frames are now discarded while an overlay is visible, closing, or settling so the selector can no longer capture and redisplay its own overlay.
- Removed the floating-button debounce so deliberate quick reopen actions stay responsive.
- Bumped the app to `versionCode 8` / `versionName 0.1.7`.

### v0.1.6

- Fixed the OCR selection box stacking bug caused by rapidly tapping the floating OCR button or reopening the selector immediately after canceling.
- Added a selection-overlay state guard, click debounce, and immediate synchronous overlay cleanup.
- Added a once-per-version **What's New** dialog in the main screen.
- Bumped the app to `versionCode 7` / `versionName 0.1.6`.

## Tech Stack

- **Language**: Kotlin
- **System APIs**: Android `WindowManager`, `MediaProjection`
- **OCR Engine**: Google ML Kit Text Recognition v2 (Japanese)
- **Japanese Tokenizer**: Kuromoji (`com.atilika.kuromoji:kuromoji-ipadic`)
- **Build System**: Gradle (CLI-first workflow without Android Studio)

## Prerequisites

- **JDK**: Java Development Kit 17
- **Android SDK**: Command-line tools (`platform-tools`, `build-tools`, Android SDK Platform)
- **Device**: Android 5.0+ (API 21+) with ARMv7, ARM64, x86, or x86_64 support

## How to Use

1. **Install the App**: Download the latest `.apk` file from the [**Releases**](../../releases) page and install it on your Android device (enable _Install unknown apps_ if prompted).
2. **Grant Overlay Permission**: Open **LootKanji** and allow **Display over other apps** permission so the floating button can appear on top of your games.
3. **Start Screen Capture**: Tap **Start** in the app and approve the **Screen Capture** permission prompt.
4. **Scan In-Game Text**: Launch your Japanese game, tap the floating **LootKanji** icon whenever unfamiliar Kanji or dialogue appears, and view the Furigana readings along with word meanings.

## Installation Notes

- The release APK is universal and includes `armeabi-v7a`, `arm64-v8a`, `x86`, and `x86_64` native libraries.
- Android 4.4 and older are not supported because ML Kit requires API 21.
- Download the release APK from the Releases page. Do not distribute `app-debug.apk`.
- Debug and release builds are signed with the same dedicated key in `C:\Users\piubi\.android\lootkanji-release.jks`; the credentials are stored in the gitignored `keystore.properties`. Back up both files because every future update must use this exact key.
- Updates require the same `applicationId` (`com.lootkanji`), the same signing certificate, and a strictly higher `versionCode`. Increase `versionCode` by at least 1 for every distributed build; `versionName` is display-only. Never decrease `versionCode` or change `applicationId`.
- Version `0.1.7` (`versionCode 8`) can update installed `0.1.6` (`versionCode 7`), `0.1.5` (`versionCode 6`), `0.1.4` (`versionCode 5`), and `0.1.3` (`versionCode 4`) builds. Only builds made before v0.1.5 with the old debug key require a one-time uninstall.
- If Android reports `There was a problem while parsing the package`, verify the APK checksum after downloading and re-download through a browser or USB. Avoid transferring the APK through messaging apps.
- If Android reports `App not installed as package appears to be invalid` even though the checksum below matches, uninstall every existing copy of LootKanji first (including other users/work profiles) and temporarily disable Play Protect scanning. If it still fails, capture the installer log:
  ```powershell
  adb logcat -c
  # Try installing the APK from Downloads/Files, then:
  adb logcat -d | findstr /i "PackageInstaller PackageManager INSTALL_ PlayProtect"
  ```
  An APK that installs with `adb install` but is rejected by the Package Installer is being blocked by the device installer or Play Protect, not by APK corruption.
- Current release: `LootKanji-v0.1.7.apk` (`versionCode 8`). SHA-256: `B7423125409A3C8523FC5BF8584F692C55D1C94591BCA48097DF088999133BE2`
- Release checklist for v0.1.8+: build `assembleRelease`, upload the APK as a **published** (not draft, not prerelease) GitHub Release tagged `vX.Y.Z` with the APK asset attached (`LootKanji-vX.Y.Z.apk`). The in-app updater reads `/releases/latest`, so drafts and prereleases are ignored. Always increment `versionCode` by at least 1 for every release.

## Build

```powershell
.\gradlew.bat assembleRelease
```

The signed APK is written to `app\build\outputs\apk\release\app-release.apk`.
