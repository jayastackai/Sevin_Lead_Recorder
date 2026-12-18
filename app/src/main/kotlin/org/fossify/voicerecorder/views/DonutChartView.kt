package org.fossify.voicerecorder.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** A ring split into coloured segments. The count in the middle is a TextView placed over it. */
class DonutChartView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private var segments: List<Pair<Int, Int>> = emptyList()
    private val density = resources.displayMetrics.density
    private val oval = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = STROKE_DP * density
    }

    /** Each segment is a count and a colour. */
    fun setSegments(segments: List<Pair<Int, Int>>) {
        this.segments = segments
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = paint.strokeWidth / 2
        oval.set(inset, inset, width - inset, height - inset)
        val total = segments.sumOf { it.first }
        if (total <= 0) {
            paint.color = EMPTY_COLOR
            canvas.drawArc(oval, 0f, FULL_CIRCLE, false, paint)
            return
        }

        var start = START_ANGLE
        for ((count, color) in segments) {
            if (count <= 0) {
                continue
            }

            val sweep = count.toFloat() / total * FULL_CIRCLE
            paint.color = color
            canvas.drawArc(oval, start, (sweep - GAP_DEGREES).coerceAtLeast(1f), false, paint)
            start += sweep
        }
    }

    private companion object {
        const val STROKE_DP = 14f
        const val EMPTY_COLOR = 0xFFEEF0F4.toInt()
        const val FULL_CIRCLE = 360f
        const val START_ANGLE = -90f
        const val GAP_DEGREES = 3f
    }
}
