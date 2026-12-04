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
- If an older LootKanji build is already installed, uninstall it first when the signing key differs.
