package com.lootkanji

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

data class WordMeaning(
    val token: FuriganaTokenizer.FuriganaToken,
    val meaning: String
)

@SuppressLint("InflateParams")
class OverlayViewManager(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onFloatingButtonClicked()
        fun onCropCaptured(bitmap: Bitmap)
        fun onResultClosed()
        fun onTranslationLanguageClicked()
    }

    class ResultCard internal constructor(
        val furiganaView: TextView,
        val translationLabelView: TextView,
        val statusView: TextView,
        val translationView: TextView,
        val wordsLabelView: TextView,
        val wordsView: TextView,
        val languageButton: Button
    )

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val inflater = LayoutInflater.from(context)

    @Suppress("DEPRECATION")
    private val overlayWindowType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private var floatingButton: View? = null
    private var floatingParams: WindowManager.LayoutParams? = null

    @Volatile
    private var cropRootView: FrameLayout? = null
    private var cropSelectionView: SelectionOverlayView? = null
    private var cropBitmap: Bitmap? = null

    @Volatile
    private var cropOverlayClosing = false

    @Volatile
    private var captureBlockedUntil = 0L

    @Volatile
    private var resultRootView: LinearLayout? = null

    val isCropOverlayVisible: Boolean
        get() = cropRootView != null

    val isCropOverlayClosing: Boolean
        get() = cropOverlayClosing

    val isCaptureBlocked: Boolean
        get() = SystemClock.elapsedRealtime() < captureBlockedUntil

    val isResultCardVisible: Boolean
        get() = resultRootView != null

    @SuppressLint("ClickableViewAccessibility")
    fun showFloatingButton(): Boolean {
        if (floatingButton != null) return true

        val buttonView = inflater.inflate(R.layout.overlay_floating_button, null) as TextView
        val size = context.resources.getDimensionPixelSize(R.dimen.overlay_button_size)
        val margin = context.resources.getDimensionPixelSize(R.dimen.overlay_button_margin)
        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (context.resources.displayMetrics.widthPixels - size - margin).coerceAtLeast(0)
            y = context.resources.displayMetrics.heightPixels / 3
        }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var dragging = false

        buttonView.setOnClickListener { listener.onFloatingButtonClicked() }
        buttonView.setOnTouchListener { view, event ->
            val currentParams = floatingParams ?: params
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = currentParams.x
                    initialY = currentParams.y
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
                        val buttonWidth = view.width.takeIf { it > 0 } ?: size
                        val buttonHeight = view.height.takeIf { it > 0 } ?: size
                        val maxX = (context.resources.displayMetrics.widthPixels - buttonWidth)
                            .coerceAtLeast(0)
                        val maxY = (context.resources.displayMetrics.heightPixels - buttonHeight)
                            .coerceAtLeast(0)
                        currentParams.x = (initialX + deltaX.roundToInt()).coerceIn(0, maxX)
                        currentParams.y = (initialY + deltaY.roundToInt()).coerceIn(0, maxY)
                        windowManager.updateViewLayout(view, currentParams)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        view.performClick()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> true

                else -> false
            }
        }

        return try {
            windowManager.addView(buttonView, params)
            floatingButton = buttonView
            floatingParams = params
            true
        } catch (_: Exception) {
            false
        }
    }

    fun showCropOverlay(bitmap: Bitmap): Boolean {
        if (cropRootView != null || cropOverlayClosing) {
            bitmap.recycle()
            return true
        }

        val root = inflater.inflate(R.layout.overlay_crop_box, null) as FrameLayout
        val selectionView = root.findViewById<SelectionOverlayView>(R.id.selectionView)
        selectionView.setFrameBitmap(bitmap)
        root.findViewById<Button>(R.id.captureButton).setOnClickListener {
            captureSelection()
        }
        root.findViewById<Button>(R.id.cancelButton).setOnClickListener {
            closeCropOverlay()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType,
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

        cropRootView = root
        cropSelectionView = selectionView
        cropBitmap = bitmap
        return try {
            windowManager.addView(root, params)
            true
        } catch (_: Exception) {
            cropRootView = null
            cropSelectionView = null
            cropBitmap = null
            bitmap.recycle()
            false
        }
    }

    fun showResultCard(): ResultCard? {
        closeResultCardInternal(notify = false)

        val root = inflater.inflate(R.layout.overlay_result_card, null) as LinearLayout
        val scrollView = root.findViewById<ScrollView>(R.id.resultScroll)
        val maxHeight = context.resources.getDimensionPixelSize(R.dimen.result_card_max_height)
        val halfScreenHeight = (context.resources.displayMetrics.heightPixels * 0.5f).roundToInt()
        val scrollParams = scrollView.layoutParams
        scrollParams.height = min(maxHeight, halfScreenHeight)
        scrollView.layoutParams = scrollParams

        val card = ResultCard(
            furiganaView = root.findViewById(R.id.furiganaText),
            translationLabelView = root.findViewById(R.id.translationLabel),
            statusView = root.findViewById(R.id.translationStatus),
            translationView = root.findViewById(R.id.translationText),
            wordsLabelView = root.findViewById(R.id.wordsLabel),
            wordsView = root.findViewById(R.id.wordsText),
            languageButton = root.findViewById(R.id.languageButton)
        )
        card.languageButton.setOnClickListener {
            listener.onTranslationLanguageClicked()
        }
        root.findViewById<Button>(R.id.closeButton).setOnClickListener {
            closeResultCard()
        }

        val params = WindowManager.LayoutParams(
            (context.resources.displayMetrics.widthPixels * 0.86f).roundToInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        return try {
            windowManager.addView(root, params)
            resultRootView = root
            card
        } catch (_: Exception) {
            resultRootView = null
            null
        }
    }

    fun closeResultCard() {
        closeResultCardInternal(notify = true)
    }

    fun destroy() {
        closeResultCardInternal(notify = false)
        closeCropOverlay()
        removeFloatingButton()
    }

    fun buildFuriganaText(tokens: List<FuriganaTokenizer.FuriganaToken>): CharSequence {
        val builder = SpannableStringBuilder()
        for (token in tokens) {
            val start = builder.length
            builder.append(token.text)
            val end = builder.length
            val furigana = token.furigana
            if (furigana != null && end > start) {
                builder.setSpan(
                    RubySpan(furigana, sp(10f)),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return builder
    }

    fun buildWordList(wordMeanings: List<WordMeaning>): CharSequence {
        val builder = SpannableStringBuilder()
        for ((index, wordMeaning) in wordMeanings.withIndex()) {
            val token = wordMeaning.token
            val wordStart = builder.length
            builder.append(token.text)
            val wordEnd = builder.length
            val furigana = token.furigana
            if (furigana != null && wordEnd > wordStart) {
                builder.setSpan(
                    RubySpan(furigana, sp(9f)),
                    wordStart,
                    wordEnd,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            builder.append("  ")
            val meaningStart = builder.length
            builder.append(wordMeaning.meaning)
            builder.setSpan(
                RelativeSizeSpan(0.82f),
                meaningStart,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            builder.setSpan(
                ForegroundColorSpan(color(R.color.text_secondary)),
                meaningStart,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (index < wordMeanings.lastIndex) {
                builder.append("\n")
            }
        }
        return builder
    }

    private fun captureSelection() {
        val bitmap = cropBitmap ?: return
        val selectionView = cropSelectionView ?: return
        if (selectionView.width <= 0 || selectionView.height <= 0) return

        val selection = selectionView.getSelectionRect()
        val scaleX = bitmap.width.toFloat() / selectionView.width.toFloat()
        val scaleY = bitmap.height.toFloat() / selectionView.height.toFloat()
        val left = (selection.left * scaleX).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (selection.top * scaleY).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = (selection.right * scaleX).roundToInt()
            .coerceIn(left + 1, bitmap.width)
        val bottom = (selection.bottom * scaleY).roundToInt()
            .coerceIn(top + 1, bitmap.height)
        val cropWidth = right - left
        val cropHeight = bottom - top

        val cropped = try {
            if (left == 0 && top == 0 &&
                cropWidth == bitmap.width && cropHeight == bitmap.height
            ) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                Bitmap.createBitmap(bitmap, left, top, cropWidth, cropHeight)
            }
        } catch (_: Exception) {
            null
        }

        closeCropOverlay()
        if (cropped != null) {
            listener.onCropCaptured(cropped)
        }
    }

    private fun closeCropOverlay() {
        val view = cropRootView
        cropOverlayClosing = true
        captureBlockedUntil = SystemClock.elapsedRealtime() + OVERLAY_CAPTURE_SETTLE_MS
        cropRootView = null
        cropSelectionView = null
        try {
            if (view != null) {
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: IllegalArgumentException) {
                }
            }
        } finally {
            cropOverlayClosing = false
            cropBitmap?.recycle()
            cropBitmap = null
        }
    }

    private fun closeResultCardInternal(notify: Boolean) {
        val view = resultRootView
        resultRootView = null
        if (view != null) {
            captureBlockedUntil =
                SystemClock.elapsedRealtime() + OVERLAY_CAPTURE_SETTLE_MS
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: IllegalArgumentException) {
            }
        }
        if (notify) {
            listener.onResultClosed()
        }
    }

    private fun removeFloatingButton() {
        val view = floatingButton
        floatingButton = null
        floatingParams = null
        if (view != null) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun color(resId: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            context.getColor(resId)
        } else {
            context.resources.getColor(resId)
        }

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        context.resources.displayMetrics
    )

    private companion object {
        const val OVERLAY_CAPTURE_SETTLE_MS = 500L
    }
}
