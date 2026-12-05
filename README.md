# LootKanji

A lightweight, native Android floating OCR overlay designed for Japanese language learners to look up unfamiliar Kanji readings (Furigana) and meanings directly while playing games.

## Features

- **Floating Screen Overlay**: Stays accessible over any running game or app using Android `WindowManager`.
- **Instant Screen Capture**: Captures targeted on-screen text seamlessly via `MediaProjection`.
- **Offline Japanese OCR**: Extracts Japanese text locally with low latency powered by Google ML Kit Text Recognition (Japanese).
- **Morphological Analysis & Furigana**: Tokenizes sentences into individual words and generates accurate Furigana readings using Kuromoji.
- **Contextual Lookup & Translation**: Displays word-by-word readings alongside definitions and automated translations.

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

1. **Install the App**: Download the latest `.apk` file from the [**Releases**](../../releases) page and install it on your Android device (enable *Install unknown apps* if prompted).
2. **Grant Overlay Permission**: Open **LootKanji** and allow **Display over other apps** permission so the floating button can appear on top of your games.
3. **Start Screen Capture**: Tap **Start** in the app and approve the **Screen Capture** permission prompt.
4. **Scan In-Game Text**: Launch your Japanese game, tap the floating **LootKanji** icon whenever unfamiliar Kanji or dialogue appears, and view the Furigana readings along with word meanings.

## Installation Notes

- The release APK is universal and includes `armeabi-v7a`, `arm64-v8a`, `x86`, and `x86_64` native libraries.
- Android 4.4 and older are not supported because ML Kit requires API 21.
- Download the release APK from the Releases page. Do not distribute `app-debug.apk`.
- Debug and release builds are signed with the same dedicated key in `C:\Users\piubi\.android\lootkanji-release.jks`; the credentials are stored in the gitignored `keystore.properties`. Back up both files because every future update must use this exact key.
- Updates require the same `applicationId` (`com.lootkanji`), the same signing certificate, and a strictly higher `versionCode`. Increase `versionCode` by at least 1 for every distributed build; `versionName` is display-only. Never decrease `versionCode` or change `applicationId`.
- Version `0.1.5` (`versionCode 6`) can update installed `0.1.3` (`versionCode 4`) and `0.1.4` (`versionCode 5`) builds. Only builds made before v0.1.5 with the old debug key require a one-time uninstall.
- If Android reports `There was a problem while parsing the package`, verify the APK checksum after downloading and re-download through a browser or USB. Avoid transferring the APK through messaging apps.
- If Android reports `App not installed as package appears to be invalid` even though the checksum below matches, uninstall every existing copy of LootKanji first (including other users/work profiles) and temporarily disable Play Protect scanning. If it still fails, capture the installer log:
  ```powershell
  adb logcat -c
  # Try installing the APK from Downloads/Files, then:
  adb logcat -d | findstr /i "PackageInstaller PackageManager INSTALL_ PlayProtect"
  ```
  An APK that installs with `adb install` but is rejected by the Package Installer is being blocked by the device installer or Play Protect, not by APK corruption.
- Current release: `LootKanji-v0.1.5.apk` (`versionCode 6`)  
  SHA-256: `8A30132B69621B1EEA817FB409736FF4193D2680B199E3CE1C46A3AC6C4F4BC7`

## Build

```powershell
.\gradlew.bat assembleRelease
```

The signed APK is written to `app\build\outputs\apk\release\app-release.apk`.
