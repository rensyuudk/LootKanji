package com.lootkanji

import android.graphics.Canvas
import android.graphics.Paint
import android.text.style.ReplacementSpan
import kotlin.math.max
import kotlin.math.roundToInt

class RubySpan(
    private val ruby: String,
    private val rubySize: Float
) : ReplacementSpan() {

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?
    ): Int {
        val baseWidth = paint.measureText(text, start, end)
        val rubyWidth = rubyPaint(paint).measureText(ruby)
        return (max(baseWidth, rubyWidth) + horizontalPadding()).roundToInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint
    ) {
        val baseWidth = paint.measureText(text, start, end)
        val paintForRuby = rubyPaint(paint)
        val rubyWidth = paintForRuby.measureText(ruby)
        val spanWidth = max(baseWidth, rubyWidth)
        val padding = horizontalPadding()
        val baseX = x + padding / 2f + (spanWidth - baseWidth) / 2f
        val rubyX = x + padding / 2f + (spanWidth - rubyWidth) / 2f
        val rubyBaseline = y - paint.textSize - rubySize * 0.25f
        canvas.drawText(ruby, rubyX, rubyBaseline, paintForRuby)
        canvas.drawText(text, start, end, baseX, y.toFloat(), paint)
    }

    private fun rubyPaint(basePaint: Paint): Paint =
        Paint(basePaint).apply {
            textSize = rubySize
            alpha = RUBY_ALPHA
        }

    private fun horizontalPadding(): Float = rubySize * 0.2f

    private companion object {
        const val RUBY_ALPHA = 190
    }
}
