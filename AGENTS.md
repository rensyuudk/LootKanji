# AGENTS.md

## Ringkasan Proyek

Aplikasi Android Kotlin berupa floating OCR overlay untuk bahasa Jepang. Aplikasi menangkap layar perangkat menggunakan `MediaProjection`, menampilkan overlay melalui `WindowManager`, menjalankan OCR dengan Google ML Kit Text Recognition Japanese, lalu memproses hasil teks dengan Kuromoji (tokenizer morfologi Jepang).

## Stack Teknologi

- Kotlin, `compileSdk 34`, `targetSdk 34`
- `WindowManager` + `TYPE_APPLICATION_OVERLAY` untuk overlay mengambang
- `MediaProjection` + `VirtualDisplay` + `ImageReader` untuk capture layar
- Google ML Kit Text Recognition Japanese (`com.google.mlkit:text-recognition-japanese`)
- Kuromoji untuk tokenisasi teks Jepang
- Foreground service bertipe `mediaProjection` (wajib untuk targetSdk 34)

## Lingkungan Pengembangan

- Windows CLI, **tanpa Android Studio** (tidak ada emulator/AVD dari IDE)
- Android SDK: `C:\Android\Sdk`
- JDK: Eclipse Temurin 17 (`JAVA_HOME` harus mengarah ke JDK 17)
- Build selalu memakai Gradle wrapper proyek, bukan Gradle global
- `local.properties` berisi `sdk.dir=C\:\\Android\\Sdk` dan tidak boleh di-commit

## Perintah Build, Install, dan Test

Build APK debug:

```powershell
.\gradlew.bat assembleDebug
```

Install ke perangkat/emulator via adb:

```powershell
"C:\Android\Sdk\platform-tools\adb.exe" install -r "app\build\outputs\apk\debug\app-debug.apk"
```

Jika `adb` sudah ada di `PATH`, cukup:

```powershell
adb install -r "app\build\outputs\apk\debug\app-debug.apk"
```

Perintah lain yang didukung:

```powershell
.\gradlew.bat clean assembleDebug   # build bersih
.\gradlew.bat lint                  # Android Lint
.\gradlew.bat testDebugUnitTest     # unit test
```

Selalu jalankan `assembleDebug` dan verifikasi instalasi lewat `adb install` setelah perubahan kode. Cek log runtime dengan `adb logcat`.

## Alur Utama

1. `MainActivity` meminta izin overlay (`Settings.ACTION_MANAGE_OVERLAY_PERMISSION`) dan consent `MediaProjection` (`MediaProjectionManager.createScreenCaptureIntent()`).
2. Foreground service bertipe `mediaProjection` memegang `MediaProjection`, membuat `VirtualDisplay` dan `ImageReader` untuk capture frame.
3. Overlay view ditambahkan ke `WindowManager` dengan `TYPE_APPLICATION_OVERLAY`.
4. Area di bawah overlay di-crop dari frame, dikirim ke ML Kit Text Recognition Japanese, lalu token Kuromoji ditampilkan pada overlay.

## Aturan Penting

- targetSdk 34: deklarasikan `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `SYSTEM_ALERT_WINDOW`, dan `android:foregroundServiceType="mediaProjection"` pada service.
- Panggil `startForeground()` sebelum memulai capture; daftarkan `MediaProjection.Callback` **sebelum** `createVirtualDisplay()` (wajib di Android 14+).
- Consent MediaProjection harus diminta ulang setiap sesi dan tidak boleh disimpan; tangani `onStop` untuk cleanup `VirtualDisplay`, `ImageReader`, dan overlay.
- Gunakan dependency ML Kit yang bundled agar OCR tetap bekerja offline.
- Kamus Kuromoji berukuran besar: inisialisasi di background thread dan muat dari assets, jangan di main thread.
- Batasi laju OCR (frame skipping) dan reuse `ImageReader`/buffer untuk menghindari ANR, jank, dan panas berlebih.
- Semua kode baru ditulis dalam Kotlin dengan coroutine untuk pekerjaan background.
- Jangan commit `local.properties`, `build/`, APK, keystore, atau file konfigurasi lokal lainnya.

## Troubleshooting

- Gradle tidak menemukan SDK: pastikan `local.properties` benar atau set `ANDROID_HOME=C:\Android\Sdk`.
- `java -version` bukan 17: perbaiki `JAVA_HOME` ke instalasi Temurin JDK 17.
- `adb` tidak dikenali: gunakan path lengkap `C:\Android\Sdk\platform-tools\adb.exe`.
- Overlay tidak muncul: pastikan izin "Display over other apps" aktif dan service sudah berjalan sebagai foreground service.
