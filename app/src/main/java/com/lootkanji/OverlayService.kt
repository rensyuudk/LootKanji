package com.lootkanji

import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class OverlayService : Service(), OverlayViewManager.Listener {

    private lateinit var mediaProjectionManager: MediaProjectionManager

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private val bitmapLock = Any()
    private var latestFrameBitmap: Bitmap? = null
    private var lastFrameAt = 0L

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var overlayViewManager: OverlayViewManager
    private lateinit var ocrProcessor: OcrProcessor
    private lateinit var tokenizer: FuriganaTokenizer
    private lateinit var translator: TextTranslator
    private var translatorPrepareJob: Job? = null
    private var ocrJob: Job? = null
    private var translationJob: Job? = null
    private var ocrGeneration = 0
    private var translationGeneration = 0
    private var ocrSession: OcrSession? = null
    private var preferredTranslationTarget = TranslationTarget.INDONESIAN
    private var selectionOverlayOpening = false

    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        mediaProjectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        overlayViewManager = OverlayViewManager(this, this)
        ocrProcessor = OcrProcessor()
        tokenizer = FuriganaTokenizer()
        translator = TextTranslator()
        translatorPrepareJob = serviceScope.launch {
            try {
                translator.prepare(TranslationTarget.INDONESIAN)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
            }
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, RESULT_CANCELED) ?: RESULT_CANCELED

        if (resultData == null || resultCode != RESULT_OK) {
            Toast.makeText(this, R.string.media_projection_denied, Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!OverlayPermission.canDraw(this)) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!startForegroundForProjection()) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (mediaProjection == null) {
            if (!startCapture(resultCode, resultData)) {
                Toast.makeText(this, R.string.media_projection_denied, Toast.LENGTH_SHORT).show()
                stopSelf()
                return START_NOT_STICKY
            }
            showOverlay()
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        resetOcrSession()
        overlayViewManager.destroy()
        cleanupCapture()
        translatorPrepareJob?.cancel()
        serviceScope.cancel()
        tokenizer.close()
        translator.close()
        ocrProcessor.close()
        stopForegroundCompat()
        isRunning = false
        super.onDestroy()
    }

    override fun onFloatingButtonClicked() {
        openSelectionOverlay()
    }

    override fun onCropCaptured(bitmap: Bitmap) {
        processCroppedBitmap(bitmap)
    }

    override fun onResultClosed() {
        resetOcrSession()
    }

    override fun onTranslationLanguageClicked() {
        toggleTranslationLanguage()
    }

    private fun startForegroundForProjection(): Boolean {
        if (foregroundStarted) return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    createNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, createNotification())
            }
            foregroundStarted = true
            true
        } catch (_: Exception) {
            Toast.makeText(this, R.string.media_projection_denied, Toast.LENGTH_SHORT).show()
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    private fun startCapture(resultCode: Int, resultData: Intent): Boolean {
        val projection = try {
            mediaProjectionManager.getMediaProjection(resultCode, resultData)
        } catch (_: Exception) {
            null
        } ?: return false

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val thread = HandlerThread("LootKanjiCapture").apply { start() }
        val handler = Handler(thread.looper)

        captureThread = thread
        captureHandler = handler
        imageReader = reader
        mediaProjection = projection

        reader.setOnImageAvailableListener({ imageReader -> handleImage(imageReader) }, handler)

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, Handler(Looper.getMainLooper()))

        val display = projection.createVirtualDisplay(
            "LootKanjiCapture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
        if (display == null) return false

        virtualDisplay = display
        return true
    }

    private fun handleImage(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            if (overlayViewManager.isCropOverlayVisible ||
                overlayViewManager.isCropOverlayClosing ||
                overlayViewManager.isCaptureBlocked ||
                overlayViewManager.isResultCardVisible
            ) {
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrameAt < FRAME_INTERVAL_MS) return
            lastFrameAt = now

            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            padded.copyPixelsFromBuffer(buffer)
            val frame = if (paddedWidth == image.width) {
                padded
            } else {
                Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also {
                    padded.recycle()
                }
            }

            synchronized(bitmapLock) {
                latestFrameBitmap?.recycle()
                latestFrameBitmap = frame
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }

    private fun latestFrameCopy(): Bitmap? = synchronized(bitmapLock) {
        latestFrameBitmap?.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun showOverlay() {
        if (!overlayViewManager.showFloatingButton()) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun openSelectionOverlay() {
        if (selectionOverlayOpening ||
            overlayViewManager.isCropOverlayVisible ||
            overlayViewManager.isCropOverlayClosing
        ) {
            return
        }

        selectionOverlayOpening = true
        try {
            if (overlayViewManager.isResultCardVisible) {
                overlayViewManager.closeResultCard()
            }

            val frame = latestFrameCopy()
            if (frame == null) {
                Toast.makeText(this, R.string.frame_not_ready, Toast.LENGTH_SHORT).show()
                return
            }

            if (!overlayViewManager.showCropOverlay(frame)) {
                Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            }
        } finally {
            selectionOverlayOpening = false
        }
    }

    private fun processCroppedBitmap(bitmap: Bitmap) {
        resetOcrSession()
        val card = overlayViewManager.showResultCard()
        if (card == null) {
            bitmap.recycle()
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            return
        }
        card.languageButton.text = preferredTranslationTarget.code

        val generation = ++ocrGeneration
        ocrJob = serviceScope.launch {
            val recognized = try {
                ocrProcessor.recognize(bitmap)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (isActive && generation == ocrGeneration) {
                    card.statusView.text = getString(R.string.ocr_failed)
                }
                return@launch
            }

            if (!isActive || generation != ocrGeneration) return@launch

            val text = recognized.trim()
            if (text.isEmpty()) {
                card.statusView.text = getString(R.string.ocr_empty)
                return@launch
            }

            serviceScope.launch(Dispatchers.IO) {
                WordRepository.recordScan(applicationContext)
            }

            val tokens = try {
                tokenizer.analyze(text)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }

            if (!isActive || generation != ocrGeneration) return@launch

            card.furiganaView.text = if (tokens.isEmpty()) {
                text
            } else {
                overlayViewManager.buildFuriganaText(tokens)
            }
            card.furiganaView.visibility = View.VISIBLE
            card.statusView.visibility = View.GONE
            card.languageButton.isEnabled = true
            card.languageButton.alpha = 1f

            val session = OcrSession(
                text = text,
                tokens = tokens,
                card = card,
                target = preferredTranslationTarget
            )
            ocrSession = session
            startTranslation(session)
        }
    }

    private fun startTranslation(session: OcrSession) {
        translationJob?.cancel()
        val generation = ++translationGeneration
        val card = session.card

        card.languageButton.text = session.target.code
        card.translationLabelView.text = getString(session.target.titleRes)
        card.translationLabelView.visibility = View.VISIBLE
        card.statusView.text = getString(R.string.translation_preparing)
        card.statusView.visibility = View.VISIBLE
        card.statusView.setOnClickListener(null)
        card.statusView.isClickable = false
        card.translationView.text = ""
        card.translationView.visibility = View.GONE
        card.wordsLabelView.visibility = View.GONE
        card.wordsView.removeAllViews()
        card.wordsView.visibility = View.GONE

        translationJob = serviceScope.launch {
            try {
                translator.prepare(session.target)
                if (!isActive || !isCurrent(session, generation)) return@launch

                card.statusView.text = getString(R.string.translation_loading)
                val translated = translator.translate(session.text, session.target)
                if (!isActive || !isCurrent(session, generation)) return@launch

                card.translationView.text = translated
                card.translationView.visibility = View.VISIBLE

                val words = contentWords(session.tokens)
                if (words.isEmpty()) {
                    card.statusView.visibility = View.GONE
                    return@launch
                }

                card.wordsLabelView.visibility = View.VISIBLE
                card.statusView.text = getString(R.string.translation_words_loading)
                val meanings = mutableListOf<WordMeaning>()
                for (token in words) {
                    if (!isActive || !isCurrent(session, generation)) return@launch
                    val meaning = try {
                        translator.translate(token.translationKey, session.target)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    if (!meaning.isNullOrBlank()) {
                        meanings += WordMeaning(token, meaning)
                    }
                }

                if (!isActive || !isCurrent(session, generation)) return@launch
                if (meanings.isNotEmpty()) {
                    if (!session.wordsRecorded) {
                        session.wordsRecorded = true
                        val recordedMeanings = meanings.toList()
                        serviceScope.launch(Dispatchers.IO) {
                            WordRepository.recordWords(applicationContext, recordedMeanings)
                        }
                    }
                    overlayViewManager.renderWordList(card.wordsView, meanings)
                    card.wordsView.visibility = View.VISIBLE
                } else {
                    card.wordsLabelView.visibility = View.GONE
                }
                card.statusView.visibility = View.GONE
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (isActive && isCurrent(session, generation)) {
                    card.statusView.text = getString(R.string.translation_unavailable)
                    card.statusView.visibility = View.VISIBLE
                    card.statusView.setOnClickListener {
                        if (ocrSession === session) {
                            startTranslation(session)
                        }
                    }
                }
            }
        }
    }

    private fun toggleTranslationLanguage() {
        val session = ocrSession ?: return
        session.target = session.target.next()
        preferredTranslationTarget = session.target
        session.card.languageButton.text = session.target.code
        startTranslation(session)
    }

    private fun isCurrent(session: OcrSession, generation: Int): Boolean =
        ocrSession === session && generation == translationGeneration

    private fun contentWords(
        tokens: List<FuriganaTokenizer.FuriganaToken>
    ): List<FuriganaTokenizer.FuriganaToken> =
        tokens.asSequence()
            .filter { it.isContentWord && it.text.isNotBlank() && it.translationKey.isNotBlank() }
            .distinctBy { it.translationKey }
            .toList()

    private fun resetOcrSession() {
        ocrJob?.cancel()
        ocrJob = null
        translationJob?.cancel()
        translationJob = null
        ocrGeneration++
        translationGeneration++
        ocrSession = null
    }

    private fun cleanupCapture() {
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null

        projectionCallback?.let { callback ->
            try {
                mediaProjection?.unregisterCallback(callback)
            } catch (_: Exception) {
            }
        }
        projectionCallback = null
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        synchronized(bitmapLock) {
            latestFrameBitmap?.recycle()
            latestFrameBitmap = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.overlay_channel_description)
        }
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    private fun notificationBuilder(): Notification.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

    private fun createNotification(): Notification {
        val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else {
                0
            }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            pendingIntentFlags
        )
        return notificationBuilder()
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.overlay_running))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private class OcrSession(
        val text: String,
        val tokens: List<FuriganaTokenizer.FuriganaToken>,
        val card: OverlayViewManager.ResultCard,
        var target: TranslationTarget,
        var wordsRecorded: Boolean = false
    )

    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "overlay_service"
        private const val NOTIFICATION_ID = 1
        private const val FRAME_INTERVAL_MS = 250L
    }
}
