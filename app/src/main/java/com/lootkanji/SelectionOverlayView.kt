package com.lootkanji

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class SelectionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.selection_dim)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.selection_border)
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.selection_handle)
        style = Paint.Style.FILL
    }
    private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.selection_handle_border)
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private val selection = RectF()
    private val frameRect = RectF()
    private val dimPath = Path().apply {
        fillType = Path.FillType.EVEN_ODD
    }
    private var frameBitmap: Bitmap? = null
    private var touchMode = MODE_NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    fun setFrameBitmap(bitmap: Bitmap) {
        frameBitmap = bitmap
        invalidate()
    }

    fun getSelectionRect(): RectF = RectF(selection)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        frameRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val selectionWidth = w * 0.6f
        val selectionHeight = h * 0.35f
        selection.set(
            (w - selectionWidth) / 2f,
            (h - selectionHeight) / 2f,
            (w + selectionWidth) / 2f,
            (h + selectionHeight) / 2f
        )
        rebuildDimPath()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        frameBitmap?.let { bitmap ->
            canvas.drawBitmap(bitmap, null, frameRect, framePaint)
        }

        canvas.drawPath(dimPath, dimPaint)
        canvas.drawRect(selection, borderPaint)

        val handleRadius = dp(12f)
        for (x in floatArrayOf(selection.left, selection.right)) {
            for (y in floatArrayOf(selection.top, selection.bottom)) {
                canvas.drawCircle(x, y, handleRadius, handlePaint)
                canvas.drawCircle(x, y, handleRadius, handleBorderPaint)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchMode = hitTest(event.x, event.y)
                if (touchMode == MODE_NONE) return false
                lastTouchX = event.x
                lastTouchY = event.y
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchMode == MODE_NONE) return false
                updateSelection(event.x - lastTouchX, event.y - lastTouchY)
                lastTouchX = event.x
                lastTouchY = event.y
                rebuildDimPath()
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchMode == MODE_NONE) return false
                touchMode = MODE_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTest(x: Float, y: Float): Int {
        val radius = dp(32f)
        if (hypot(x - selection.left, y - selection.top) <= radius) return MODE_TOP_LEFT
        if (hypot(x - selection.right, y - selection.top) <= radius) return MODE_TOP_RIGHT
        if (hypot(x - selection.left, y - selection.bottom) <= radius) return MODE_BOTTOM_LEFT
        if (hypot(x - selection.right, y - selection.bottom) <= radius) return MODE_BOTTOM_RIGHT
        if (selection.contains(x, y)) return MODE_MOVE
        return MODE_NONE
    }

    private fun updateSelection(dx: Float, dy: Float) {
        val minimumSize = min(dp(96f), min(width.toFloat(), height.toFloat()) * 0.5f)
        when (touchMode) {
            MODE_MOVE -> {
                val left = (selection.left + dx)
                    .coerceIn(0f, width.toFloat() - selection.width())
                val top = (selection.top + dy)
                    .coerceIn(0f, height.toFloat() - selection.height())
                selection.offsetTo(left, top)
            }

            MODE_TOP_LEFT -> {
                selection.left = (selection.left + dx)
                    .coerceIn(0f, selection.right - minimumSize)
                selection.top = (selection.top + dy)
                    .coerceIn(0f, selection.bottom - minimumSize)
            }

            MODE_TOP_RIGHT -> {
                selection.right = (selection.right + dx)
                    .coerceIn(selection.left + minimumSize, width.toFloat())
                selection.top = (selection.top + dy)
                    .coerceIn(0f, selection.bottom - minimumSize)
            }

            MODE_BOTTOM_LEFT -> {
                selection.left = (selection.left + dx)
                    .coerceIn(0f, selection.right - minimumSize)
                selection.bottom = (selection.bottom + dy)
                    .coerceIn(selection.top + minimumSize, height.toFloat())
            }

            MODE_BOTTOM_RIGHT -> {
                selection.right = (selection.right + dx)
                    .coerceIn(selection.left + minimumSize, width.toFloat())
                selection.bottom = (selection.bottom + dy)
                    .coerceIn(selection.top + minimumSize, height.toFloat())
            }
        }
    }

    private fun rebuildDimPath() {
        dimPath.reset()
        dimPath.addRect(frameRect, Path.Direction.CW)
        dimPath.addRect(selection, Path.Direction.CW)
    }

    @Suppress("DEPRECATION")
    private fun color(resId: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            context.getColor(resId)
        } else {
            resources.getColor(resId)
        }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        const val MODE_NONE = 0
        const val MODE_MOVE = 1
        const val MODE_TOP_LEFT = 2
        const val MODE_TOP_RIGHT = 3
        const val MODE_BOTTOM_LEFT = 4
        const val MODE_BOTTOM_RIGHT = 5
    }
}
