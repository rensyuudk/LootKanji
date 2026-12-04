package com.lootkanji

import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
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

    private var overlayView: TextView? = null
    @Volatile
    private var selectionOverlayView: FrameLayout? = null
    private var selectionCropView: SelectionOverlayView? = null
    private var selectionBitmap: Bitmap? = null
    @Volatile
    private var resultOverlayView: LinearLayout? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var textRecognizer: TextRecognizer
    private lateinit var analyzer: JapaneseAnalyzer
    private lateinit var translator: JapaneseTranslator
    private var translatorPrepareJob: Job? = null
    private var ocrJob: Job? = null
    private var translationJob: Job? = null
    private var ocrGeneration = 0
    private var translationGeneration = 0
    private var ocrSession: OcrSession? = null
    private var preferredTranslationTarget = TranslationTarget.INDONESIAN

    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        mediaProjectionManager = getSystemService(MediaProjectionManager::class.java)
        textRecognizer = TextRecognition.getClient(
            JapaneseTextRecognizerOptions.Builder().build()
        )
        analyzer = JapaneseAnalyzer()
        translator = JapaneseTranslator()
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

        if (!Settings.canDrawOverlays(this)) {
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
        closeSelectionOverlay()
        closeResultOverlay()
        removeOverlay()
        cleanupCapture()
        ocrJob?.cancel()
        translationJob?.cancel()
        translatorPrepareJob?.cancel()
        serviceScope.cancel()
        analyzer.close()
        translator.close()
        textRecognizer.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        isRunning = false
        super.onDestroy()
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
            if (selectionOverlayView != null || resultOverlayView != null) return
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
        if (overlayView != null) return

        val size = dp(64)
        val buttonView = TextView(this).apply {
            text = getString(R.string.overlay_button_text)
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.overlay_content_description)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3949AB"))
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(6).toFloat()
            setOnClickListener { openSelectionOverlay() }
        }

        val layoutParams = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels - size - dp(24)).coerceAtLeast(0)
            y = resources.displayMetrics.heightPixels / 3
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var dragging = false

        buttonView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val deltaX = event.rawX - initialTouchX
                    val deltaY = event.rawY - initialTouchY
                    if (!dragging && (abs(deltaX) > touchSlop || abs(deltaY) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val maxX = (resources.displayMetrics.widthPixels - buttonView.width)
                            .coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - buttonView.height)
                            .coerceAtLeast(0)
                        layoutParams.x = (initialX + deltaX.roundToInt()).coerceIn(0, maxX)
                        layoutParams.y = (initialY + deltaY.roundToInt()).coerceIn(0, maxY)
                        windowManager.updateViewLayout(buttonView, layoutParams)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        buttonView.performClick()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> true

                else -> false
            }
        }

        try {
            windowManager.addView(buttonView, layoutParams)
            overlayView = buttonView
        } catch (_: Exception) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun openSelectionOverlay() {
        if (selectionOverlayView != null) return
        closeResultOverlay()

        val frame = latestFrameCopy()
        if (frame == null) {
            Toast.makeText(this, R.string.frame_not_ready, Toast.LENGTH_SHORT).show()
            return
        }

        val cropView = SelectionOverlayView(this).apply { setFrameBitmap(frame) }
        val hintView = TextView(this).apply {
            text = getString(R.string.selection_hint)
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = roundedBackground(Color.parseColor("#CC000000"), dp(12).toFloat())
        }

        val captureButton = Button(this).apply {
            text = getString(R.string.capture_area)
            setOnClickListener { captureSelection() }
        }
        val cancelButton = Button(this).apply {
            text = getString(R.string.cancel)
            setOnClickListener { closeSelectionOverlay() }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBackground(Color.parseColor("#E6000000"), dp(16).toFloat())
            addView(captureButton)
            addView(
                cancelButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(12) }
            )
        }

        val container = FrameLayout(this).apply {
            addView(
                cropView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                hintView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply { topMargin = dp(24) }
            )
            addView(
                controls,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply { bottomMargin = dp(48) }
            )
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        selectionOverlayView = container
        selectionCropView = cropView
        selectionBitmap = frame
        try {
            windowManager.addView(container, params)
        } catch (_: Exception) {
            selectionOverlayView = null
            selectionCropView = null
            selectionBitmap = null
            frame.recycle()
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    private fun captureSelection() {
        val cropView = selectionCropView ?: return
        val bitmap = selectionBitmap ?: return
        if (cropView.width <= 0 || cropView.height <= 0) return

        val selection = cropView.getSelectionRect()
        val scaleX = bitmap.width.toFloat() / cropView.width.toFloat()
        val scaleY = bitmap.height.toFloat() / cropView.height.toFloat()
        val left = (selection.left * scaleX).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (selection.top * scaleY).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = (selection.right * scaleX).roundToInt()
            .coerceIn(left + 1, bitmap.width)
        val bottom = (selection.bottom * scaleY).roundToInt()
            .coerceIn(top + 1, bitmap.height)
        val cropWidth = right - left
        val cropHeight = bottom - top

        val cropped = if (left == 0 && top == 0 &&
            cropWidth == bitmap.width && cropHeight == bitmap.height
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return
        } else {
            Bitmap.createBitmap(bitmap, left, top, cropWidth, cropHeight)
        }

        closeSelectionOverlay()
        processCroppedBitmap(cropped)
    }

    private fun closeSelectionOverlay() {
        val view = selectionOverlayView
        selectionOverlayView = null
        selectionCropView = null
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
            }
        }
        selectionBitmap?.recycle()
        selectionBitmap = null
    }

    private fun showOcrCard(): OcrCardViews? {
        closeResultOverlay()

        val titleView = TextView(this).apply {
            text = getString(R.string.ocr_result_title)
            setTextColor(Color.BLACK)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        val languageButton = Button(this).apply {
            text = preferredTranslationTarget.code
            textSize = 13f
            isAllCaps = false
            isEnabled = false
            contentDescription = getString(R.string.translation_language_content_description)
            setOnClickListener { toggleTranslationLanguage() }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                titleView,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                languageButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val furiganaView = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.parseColor("#202124"))
            setPadding(0, dp(8), 0, 0)
            setLineSpacing(dp(16).toFloat(), 1f)
            visibility = View.GONE
        }
        val translationLabelView = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3949AB"))
            setPadding(0, dp(16), 0, 0)
            visibility = View.GONE
        }
        val statusView = TextView(this).apply {
            text = getString(R.string.ocr_processing)
            textSize = 15f
            setTextColor(Color.parseColor("#5F6368"))
            setPadding(0, dp(8), 0, 0)
        }
        val translationView = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.parseColor("#202124"))
            setPadding(0, dp(6), 0, dp(8))
            visibility = View.GONE
        }
        val wordsLabelView = TextView(this).apply {
            text = getString(R.string.ocr_words_title)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3949AB"))
            setPadding(0, dp(16), 0, 0)
            visibility = View.GONE
        }
        val wordsView = TextView(this).apply {
            textSize = 19f
            setTextColor(Color.parseColor("#202124"))
            setPadding(0, dp(12), 0, 0)
            setLineSpacing(dp(12).toFloat(), 1f)
            visibility = View.GONE
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(furiganaView)
            addView(translationLabelView)
            addView(statusView)
            addView(translationView)
            addView(wordsLabelView)
            addView(wordsView)
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = false
            addView(
                content,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        val closeButton = Button(this).apply {
            text = getString(R.string.close)
            setOnClickListener { closeResultOverlay() }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedBackground(Color.WHITE, dp(16).toFloat())
            addView(titleRow)
            addView(
                scrollView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    min(dp(320), (resources.displayMetrics.heightPixels * 0.5f).roundToInt())
                ).apply { topMargin = dp(8) }
            )
            addView(
                closeButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                    gravity = Gravity.END
                }
            )
        }

        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.86f).roundToInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }

        return try {
            windowManager.addView(container, params)
            resultOverlayView = container
            OcrCardViews(
                furiganaView = furiganaView,
                translationLabelView = translationLabelView,
                statusView = statusView,
                translationView = translationView,
                wordsLabelView = wordsLabelView,
                wordsView = wordsView,
                languageButton = languageButton
            )
        } catch (_: Exception) {
            resultOverlayView = null
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            null
        }
    }

    private fun processCroppedBitmap(bitmap: Bitmap) {
        val card = showOcrCard()
        if (card == null) {
            bitmap.recycle()
            return
        }

        val generation = ++ocrGeneration
        ocrJob = serviceScope.launch {
            val recognized = try {
                recognizeText(bitmap)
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

            val tokens = try {
                analyzer.analyze(text)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }

            if (!isActive || generation != ocrGeneration) return@launch

            card.furiganaView.text = if (tokens.isEmpty()) {
                text
            } else {
                buildFuriganaText(tokens)
            }
            card.furiganaView.visibility = View.VISIBLE
            card.statusView.visibility = View.GONE
            card.languageButton.isEnabled = true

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
        card.wordsView.text = ""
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
                val meanings = mutableListOf<WordTranslation>()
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
                        meanings += WordTranslation(token, meaning)
                    }
                }

                if (!isActive || !isCurrent(session, generation)) return@launch
                if (meanings.isNotEmpty()) {
                    card.wordsView.text = buildWordList(meanings)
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
        tokens: List<JapaneseAnalyzer.FuriganaToken>
    ): List<JapaneseAnalyzer.FuriganaToken> =
        tokens.asSequence()
            .filter { it.isContentWord && it.text.isNotBlank() && it.translationKey.isNotBlank() }
            .distinctBy { it.translationKey }
            .toList()

    private fun buildWordList(translations: List<WordTranslation>): CharSequence {
        val builder = SpannableStringBuilder()
        for ((index, translation) in translations.withIndex()) {
            val token = translation.token
            val wordStart = builder.length
            builder.append(token.text)
            val wordEnd = builder.length
            val furigana = token.furigana
            if (furigana != null && wordEnd > wordStart) {
                builder.setSpan(
                    RubySpan(furigana, sp(9)),
                    wordStart,
                    wordEnd,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            builder.append("  ")
            val meaningStart = builder.length
            builder.append(translation.meaning)
            builder.setSpan(
                RelativeSizeSpan(0.82f),
                meaningStart,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            builder.setSpan(
                ForegroundColorSpan(Color.parseColor("#5F6368")),
                meaningStart,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (index < translations.lastIndex) {
                builder.append("\n")
            }
        }
        return builder
    }

    private suspend fun recognizeText(bitmap: Bitmap): String =
        suspendCancellableCoroutine { continuation ->
            val task = try {
                textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
            } catch (error: Exception) {
                bitmap.recycle()
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
                return@suspendCancellableCoroutine
            }

            task.addOnSuccessListener { result ->
                if (continuation.isActive) {
                    continuation.resume(result.text)
                }
            }.addOnFailureListener { error ->
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
            }.addOnCompleteListener {
                bitmap.recycle()
            }
        }

    private fun buildFuriganaText(tokens: List<JapaneseAnalyzer.FuriganaToken>): CharSequence {
        val builder = SpannableStringBuilder()
        for (token in tokens) {
            val start = builder.length
            builder.append(token.text)
            val end = builder.length
            val furigana = token.furigana
            if (furigana != null && end > start) {
                builder.setSpan(
                    RubySpan(furigana, sp(10)),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return builder
    }

    private fun closeResultOverlay() {
        ocrJob?.cancel()
        ocrJob = null
        translationJob?.cancel()
        translationJob = null
        ocrGeneration++
        translationGeneration++
        ocrSession = null
        val view = resultOverlayView
        resultOverlayView = null
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    private fun removeOverlay() {
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
            }
        }
        overlayView = null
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
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.overlay_channel_description)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.overlay_running))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun roundedBackground(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun sp(value: Int): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value.toFloat(),
        resources.displayMetrics
    )

    private class OcrCardViews(
        val furiganaView: TextView,
        val translationLabelView: TextView,
        val statusView: TextView,
        val translationView: TextView,
        val wordsLabelView: TextView,
        val wordsView: TextView,
        val languageButton: Button
    )

    private class OcrSession(
        val text: String,
        val tokens: List<JapaneseAnalyzer.FuriganaToken>,
        val card: OcrCardViews,
        var target: TranslationTarget
    )

    private data class WordTranslation(
        val token: JapaneseAnalyzer.FuriganaToken,
        val meaning: String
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
