# ARCHITECTURE.md â€” LootKanji (checkpoint v0.1.7 / versionCode 8)

> Dokumen hasil audit arsitektur proyek. Menjelaskan struktur direktori, konfigurasi build, kode sumber Kotlin, resource, serta alur data end-to-end aplikasi LootKanji.

---

## 1. Pohon Struktur Proyek (Directory Tree)

Struktur (root â†’ app/src/main/), abaikan .git, .gradle, build, captures:

```text
LootKanji/
    |- .gitignore
    |- AGENTS.md
    |- README.md
    |- build.gradle.kts
    |- settings.gradle.kts
    |- gradle.properties
    |- gradlew
    |- gradlew.bat
    |- local.properties
    |- keystore.properties
    |- opencode.json
    |- apk/
    |- app/
    |    |- build.gradle.kts
    |    |- src/
    |        |- main/
    |        |- AndroidManifest.xml
    |        |    |- java/com/lootkanji/
    |        |    |- MainActivity.kt
    |        |    |- OverlayService.kt
    |        |    |- OverlayViewManager.kt
    |        |    |- SelectionOverlayView.kt
    |        |    |- OcrProcessor.kt
    |        |    |- FuriganaTokenizer.kt
    |        |    |- TextTranslator.kt
    |        |    |- OverlayPermission.kt
    |        |    |- RubySpan.kt
    |        |- res/
    |        |    |- drawable/
    |        |    |    |- ic_launcher.xml
    |        |    |    |- bg_overlay_button.xml
    |        |    |    |- bg_selection_hint.xml
    |        |    |    |- bg_selection_controls.xml
    |        |    |    |- bg_result_card.xml
    |        |    |- layout/
    |        |    |    |- activity_main.xml
    |        |    |    |- overlay_floating_button.xml
    |        |    |    |- overlay_crop_box.xml
    |        |    |    |- overlay_result_card.xml
    |        |    |- values/
    |        |        |- colors.xml
    |        |        |- dimens.xml
    |        |        |- strings.xml
    |        |- debug/
    |- gradle/
        |- wrapper/
            |- gradle-wrapper.jar
            |- gradle-wrapper.properties
```

Catatan: tidak ada `assets/`, `res/xml/`, `res/mipmap/`, `styles.xml`, `themes.xml`; `app/src/debug/` kosong.

## 2. Penjelasan Folder & File Konfigurasi Root

- `build.gradle.kts` (root): plugin `com.android.application` 8.5.2 + `org.jetbrains.kotlin.android` 1.9.24 (`apply false`).
- `settings.gradle.kts`: pluginManagement (google, mavenCentral, gradlePluginPortal); dependencyResolutionManagement dengan `FAIL_ON_PROJECT_REPOS`; `rootProject.name = "LootKanji"`; `include(":app")`.
- `gradle.properties`: jvmargs `-Xmx2048m -Dfile.encoding=UTF-8`, `org.gradle.parallel=true`, `android.useAndroidX=true`, `android.nonTransitiveRClass=true`, `kotlin.code.style=official`.
- `local.properties`: `sdk.dir=C:\Android\Sdk` (di-gitignore).
- `keystore.properties`: kredensial signing release (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) â€” secret, di-gitignore.
- `opencode.json`: provider `9router` (baseURL `http://127.0.0.1:20128/v1`), model `ocr-combo` â€” di-gitignore.
- `AGENTS.md`: panduan pengembangan (di-gitignore).
- `README.md`: fitur, changelog v0.1.7, prasyarat, catatan signing.
- `.gitignore`: mengabaikan `.gradle/`, `/local.properties`, `/.idea/`, `/build/`, `/app/build/`, `/captures/`, `/apk`, `*.apk`, `keystore.properties`, `opencode.json`, `AGENTS.md`, `*.jks`, dll.
- `gradlew`, `gradlew.bat`, `gradle/wrapper/`: Gradle wrapper (distribusi Gradle 8.7).
- `apk/`: arsip APK rilis (v0.1.2â€“v0.1.7).
- `app/build.gradle.kts`: namespace `com.lootkanji`; compileSdk 34, minSdk 21, targetSdk 34; versionCode 8, versionName 0.1.7; ndk abiFilters (arm64-v8a, armeabi-v7a, x86, x86_64); signing config "release" dari `keystore.properties` (debug & release memakai keystore yang sama); dependencies: ML Kit Japanese 16.0.1, ML Kit Translate 17.0.3, Kuromoji ipadic 0.9.0, kotlinx-coroutines-android 1.8.1; jvmTarget 17.

## 3. Penjelasan Kode Sumber (`app/src/main/java/com/lootkanji/`)

### 3.1 UI / Activity

#### `MainActivity.kt`
a. Tanggung jawab utama: launcher activity; inflates `activity_main.xml`; menampilkan status izin overlay; dialog What's New (SharedPreferences `lootkanji_preferences`, key `last_seen_version_code`); meminta izin notifikasi (Android 13+); memulai/menghentikan `OverlayService`; meminta consent `MediaProjection`.
b. Alur kerja & hubungan: dipanggil oleh sistem (launcher) dan `OverlayService` (PendingIntent notifikasi). Memanggil `OverlayPermission.canDraw()`, `OverlayService.isRunning`, `startActivityForResult(createScreenCaptureIntent(), 200)`, dan start/stop service dengan intent membawa `EXTRA_RESULT_CODE`/`EXTRA_RESULT_DATA`. `onResume` â†’ updatePermissionUi; `onActivityResult` â†’ requestNotificationPermissionIfNeeded â†’ start service.

#### `SelectionOverlayView.kt`
a. Tanggung jawab utama: view interaktif seleksi â€” menggambar frame bitmap, overlay gelap luar kotak (path EVEN_ODD), border kotak, 4 handle; gestur geser/melokasi (MODE_MOVE, MODE_TOP_LEFT, MODE_TOP_RIGHT, MODE_BOTTOM_LEFT, MODE_BOTTOM_RIGHT) dengan ukuran minimum.
b. Alur kerja & hubungan: dipanggil oleh `OverlayViewManager` (inflate `overlay_crop_box.xml`, `setFrameBitmap`, `getSelectionRect` saat Ambil Area). Hanya memakai resource warna.

### 3.2 Floating Overlay & WindowManager

#### `OverlayViewManager.kt`
a. Tanggung jawab utama: pemilik semua window overlay via WindowManager (`TYPE_APPLICATION_OVERLAY`): tombol OCR mengambang (drag), overlay seleksi, kartu hasil; buildFuriganaText/buildWordList dengan span `RubySpan`; captureSelection() mengonversi rect seleksi ke bitmap crop; state flags (isCropOverlayVisible, isCropOverlayClosing, isCaptureBlocked, isResultCardVisible); interface `Listener` (onFloatingButtonClicked, onCropCaptured, onResultClosed, onTranslationLanguageClicked).
b. Alur kerja & hubungan: dipanggil oleh `OverlayService` (showFloatingButton, showCropOverlay, showResultCard, buildFuriganaText, buildWordList, closeResultCard, destroy). Memanggil `SelectionOverlayView` (setFrameBitmap, getSelectionRect) dan `RubySpan`. `closeCropOverlay()` sinkron removeViewImmediate + recycle + settle 500 ms (`OVERLAY_CAPTURE_SETTLE_MS`).

#### `OverlayService.kt`
a. Tanggung jawab utama: foreground service bertipe `mediaProjection` â€” jantung aplikasi. startForeground (type mediaProjection) sebelum capture; capture `MediaProjection` â†’ `VirtualDisplay` + `ImageReader` (daftar `MediaProjection.Callback` sebelum `createVirtualDisplay`); loop frame (rate limit 250 ms, `FRAME_INTERVAL_MS`); discard frame saat overlay terlihat (perbaikan v0.1.7); simpan `latestFrameBitmap`; lifecycle overlay (floating button, seleksi, kartu) lewat listener; orchestrasi pipeline OCR â†’ Kuromoji â†’ terjemahan; cleanup di `onDestroy` (VirtualDisplay, ImageReader, projection, thread).
b. Alur kerja & hubungan: dipanggil oleh `MainActivity` (startForegroundService). Memanggil `mediaProjectionManager.getMediaProjection`, `ImageReader.newInstance`, `projection.registerCallback`, `projection.createVirtualDisplay`, `reader.setOnImageAvailableListener` â†’ `handleImage`. Listener: `onFloatingButtonClicked` â†’ `openSelectionOverlay()` (tutup kartu hasil, ambil `latestFrameCopy()`, `showCropOverlay(frame)`); `onCropCaptured` â†’ `processCroppedBitmap()` (resetOcrSession, showResultCard, ocrJob); `onResultClosed` â†’ `resetOcrSession()`; `onTranslationLanguageClicked` â†’ `toggleTranslationLanguage()` (target.next() â†’ IDâ†”EN â†’ startTranslation).

### 3.3 OCR ML Kit & Tokenizer Kuromoji

#### `OcrProcessor.kt`
a. Tanggung jawab utama: wrapper OCR Google ML Kit **Text Recognition Japanese**. Membuat `TextRecognizer` dari `JapaneseTextRecognizerOptions` (bundled â†’ offline). `suspend fun recognize(bitmap): String` via `suspendCancellableCoroutine` wrapping Task; bitmap di-recycle di `addOnCompleteListener`. `close()` menutup recognizer.
b. Alur kerja & hubungan: dipanggil oleh `OverlayService.processCroppedBitmap()` di coroutine `ocrJob`. Menerima bitmap crop dari `OverlayViewManager.captureSelection()` (via listener). Tidak memanggil file Kotlin lain.

#### `FuriganaTokenizer.kt`
a. Tanggung jawab utama: tokenisasi dengan **Kuromoji ipadic**. `Tokenizer` dibuat lazy di background (`CoroutineScope(SupervisorJob() + Dispatchers.Default)`); `analyze(text)` serial dengan `Mutex`. Hasil `List<FuriganaToken>`: text (surface), furigana (reading katakanaâ†’hiragana, hanya untuk token ber-Kanji dengan reading ber-kana), baseForm, partOfSpeech; `isContentWord` ber-POS set (åè©ž, å‹•è©ž, å½¢å®¹è©ž, å‰¯è©ž, æŽ¥ç¶šè©ž, é€£ä½“è©ž, æ„Ÿå‹•è©ž); `translationKey`.
b. Alur kerja & hubungan: dipanggil oleh `OverlayService` (analyze setelah OCR; contentWords) dan `OverlayViewManager` (buildFuriganaText, buildWordList). `close()` membatalkan scope.

### 3.4 Translation / Dictionary

#### `TextTranslator.kt`
a. Tanggung jawab utama: ML Kit Translate (source bahasa Jepang, target ID/EN). Enum `TranslationTarget(code, mlKitLanguage, titleRes, next())`; mutex per target; cache terjemahan per target; `prepare()` memanggil `downloadModelIfNeeded()`; helper `Task<T>.awaitResult()`.
b. Alur kerja & hubungan: dipanggil oleh `OverlayService` (prepare, translate teks penuh, translate token.translationKey). `close()` menutup translator.

### 3.5 State & SharedPreferences

- `MainActivity.kt`: SharedPreferences "lootkanji_preferences", key "last_seen_version_code" (dialog What's New).
- `OverlayService.kt`: ocrJob/translationJob, ocrGeneration/translationGeneration (anti-race guard), ocrSession (OcrSession: text, tokens, card, target var), selectionOverlayOpening, translatorPrepareJob, preferredTranslationTarget (default INDONESIAN), latestFrameBitmap/lastFrameAt, foregroundStarted.
- `OverlayViewManager.kt`: floatingButton, cropRootView, cropSelectionView, cropBitmap, resultRootView, cropOverlayClosing, captureBlockedUntil (settle 500 ms, `OVERLAY_CAPTURE_SETTLE_MS`).

### 3.6 Utils/Helpers

#### `OverlayPermission.kt`
a. Tanggung jawab utama: cek izin overlay (`SYSTEM_ALERT_WINDOW`).
b. Dipanggil oleh `MainActivity` dan `OverlayService`.

#### `RubySpan.kt`
a. Tanggung jawab utama: `ReplacementSpan` yang menggambar ruby (furigana) di atas teks dasar; getSize = max(baseWidth, rubyWidth)+padding; draw ruby di baseline `y - textSize - rubySize*0.25`; rubySize, alpha 190.
b. Dipakai oleh `OverlayViewManager.buildFuriganaText` (rubySize 10sp) dan `buildWordList` (rubySize 9sp).

## 4. Penjelasan Resource & Manifest

### 4.1 AndroidManifest.xml
- uses-permission: SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION, POST_NOTIFICATIONS, INTERNET, ACCESS_NETWORK_STATE.
- application: allowBackup=true, icon=@drawable/ic_launcher, label=@string/app_name, supportsRtl=true, theme=@android:style/Theme.Material.Light.NoActionBar.
- activity .MainActivity exported=true dengan intent-filter MAIN/LAUNCHER.
- service .OverlayService exported=false, android:foregroundServiceType="mediaProjection".
- Tidak ada res/xml.

### 4.2 res/
- layout/activity_main.xml: ScrollView â†’ LinearLayout (padding @dimen/screen_padding) berisi TextView appTitle, TextView permissionStatus, tombol openSettingsButton, startButton, stopButton.
- layout/overlay_floating_button.xml: TextView (id overlayButton) ukuran @dimen/overlay_button_size, background @drawable/bg_overlay_button, clickable/focusable, elevation 6dp, text @string/overlay_button_text, contentDescription @string/overlay_content_description.
- layout/overlay_crop_box.xml: FrameLayout â†’ SelectionOverlayView (id selectionView), TextView selectionHint (background @drawable/bg_selection_hint), LinearLayout dengan tombol captureButton ("Ambil Area") dan cancelButton ("Batal") (background @drawable/bg_selection_controls).
- layout/overlay_result_card.xml: LinearLayout (background @drawable/bg_result_card) berisi resultTitle, languageButton (disabled default), ScrollView (id resultScroll, tinggi min(@dimen/result_card_max_height, setengah layar)) berisi furiganaText, translationLabel, translationStatus, translationText, wordsLabel, wordsText, dan tombol closeButton.
- drawable/ic_launcher.xml: vektor 108dp (#3949AB, bentuk lingkaran putih/biru, garis putih).
- drawable/bg_overlay_button.xml: oval, solid @color/brand_primary, stroke 2dp @color/overlay_button_stroke.
- drawable/bg_selection_hint.xml: rectangle, solid @color/selection_hint_background, corners 12dp.
- drawable/bg_selection_controls.xml: rectangle, solid @color/selection_controls_background, corners 16dp.
- drawable/bg_result_card.xml: rectangle, solid @color/result_card_background, corners 16dp.
- values/colors.xml: brand_primary #3949AB; overlay_button_text #FFFFFF; overlay_button_stroke #FFFFFF; selection_dim #AA000000; selection_border #FFFFFF; selection_handle #3949AB; selection_handle_border #FFFFFF; selection_hint_background #CC000000; selection_controls_background #E6000000; result_card_background #FFFFFF; text_primary #202124; text_secondary #5F6368.
- values/dimens.xml: screen_padding 24dp; button_top_margin 12dp; overlay_button_size 64dp; overlay_button_margin 24dp; overlay_button_stroke 2dp; result_card_max_height 320dp; result_card_horizontal_padding 18dp; result_card_vertical_padding 16dp.
- values/strings.xml: string UI (app_name, status izin overlay, tombol, teks seleksi, hasil OCR, kata, terjemahan ID/EN, What's New v0.1.7).

## 5. Ringkasan Alur Data End-to-End (Data Flow)

1. **Persiapan sesi (MainActivity):** tombol Start â†’ cek izin overlay â†’ `createScreenCaptureIntent()` â†’ `onActivityResult` (RESULT_OK) â†’ `requestNotificationPermissionIfNeeded()` (Android 13+) â†’ `startForegroundService(OverlayService)` dengan intent membawa `EXTRA_RESULT_CODE`/`EXTRA_RESULT_DATA` (consent MediaProjection tidak disimpan, dikirim langsung ke service).
2. **OverlayService.onStartCommand â†’ capture (OverlayService):** validasi intent/izin â†’ `startForegroundForProjection()` (`startForeground` dengan type `mediaProjection`) â†’ `startCapture()`: `getMediaProjection()` â†’ daftarkan `MediaProjection.Callback` (`onStop` â†’ `stopSelf()`) â†’ `ImageReader` (2 buffer) â†’ `HandlerThread("LootKanjiCapture")` â†’ `setOnImageAvailableListener` â†’ `createVirtualDisplay` (reader.surface) â†’ `showOverlay()` â†’ `OverlayViewManager.showFloatingButton()` (tombol OCR).
3. **Loop frame (OverlayService.handleImage):** buang frame saat overlay terlihat/closing/blocked (perbaikan v0.1.7) â†’ rate limit 250 ms (`FRAME_INTERVAL_MS`) â†’ salin buffer Image â†’ Bitmap (menangani row padding stride) â†’ simpan `latestFrameBitmap`.
4. **Tombol OCR ditekan â†’ seleksi (OverlayService â†’ OverlayViewManager â†’ SelectionOverlayView):** `onFloatingButtonClicked` â†’ `openSelectionOverlay()` â†’ tutup kartu hasil â†’ ambil `latestFrameCopy()` â†’ `showCropOverlay(frame)` â†’ inflate `overlay_crop_box.xml` â†’ `SelectionOverlayView.setFrameBitmap(frame)`. User geser/menarik handle â†’ rect â†’ "Ambil Area" â†’ `captureSelection()` mengonversi rect view â†’ bitmap (scaleX/scaleY, bounds) â†’ crop bitmap â†’ `closeCropOverlay()` (removeViewImmediate + recycle + settle 500 ms) â†’ `onCropCaptured(cropped)` â†’ `OverlayService.processCroppedBitmap()`.
5. **OCR & tokenisasi (OverlayService.processCroppedBitmap â†’ OcrProcessor â†’ FuriganaTokenizer):** `resetOcrSession()` â†’ `showResultCard()` (inflate `overlay_result_card.xml`) â†’ coroutine `ocrJob`: `OcrProcessor.recognize(bitmap)` (ML Kit Japanese; bitmap recycle setelah task) â†’ text; `tokenizer.analyze(text)` (Kuromoji) â†’ `List<FuriganaToken>`; `buildFuriganaText(tokens)` mengisi SpannableStringBuilder dengan span `RubySpan(furigana, 10sp)` per token â†’ `card.furiganaView`. Buat `OcrSession` â†’ `startTranslation(session)`.
6. **Terjemahan & kosakata (OverlayService.startTranslation â†’ TextTranslator):** guard generasi â†’ `translator.prepare(target)` (`downloadModelIfNeeded`) â†’ `translator.translate(session.text, target)` (cache) â†’ `card.translationView`; kata konten (`contentWords()`: `isContentWord`, text & translationKey tidak kosong, distinctBy translationKey) masing-masing `translate(token.translationKey)` â†’ kumpulkan `WordMeaning` â†’ `buildWordList(meanings)` (RubySpan rubySize 9sp, `RelativeSizeSpan(0.82f)`, `ForegroundColorSpan(text_secondary)`) â†’ `card.wordsView`. Toggle bahasa via `languageButton` â†’ `toggleTranslationLanguage()` â†’ `target.next()` (IDâ†”EN) â†’ `startTranslation` ulang.
7. **Tampilan di layar:** kartu result (window via `WindowManager`, lebar 86%, scroll tinggi min(320dp, setengah layar)) menampilkan furigana + terjemahan + kosakata. Frame terkini tetap menangkap layar, tetapi frame tidak dipakai sementara overlay terlihat.
8. **Penutup:** tombol Tutup â†’ `closeResultCard()` â†’ `onResultClosed()` â†’ `resetOcrSession()` (cancel job). Service berhenti â†’ `onDestroy()`: cleanup capture, tokenizer, translator, ocrProcessor, `stopForegroundCompat()`.
