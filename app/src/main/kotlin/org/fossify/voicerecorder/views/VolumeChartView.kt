package org.fossify.voicerecorder.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import org.fossify.voicerecorder.helpers.DayPoint

/** One bar per day with the number of calls above it and the date below it. The last bar (today) is highlighted. */
class VolumeChartView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private var points: List<DayPoint> = emptyList()
    private var barColor = DEFAULT_BAR
    private val density = resources.displayMetrics.density

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BASE_COLOR
        strokeWidth = density
    }
    private val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COUNT_COLOR
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = sp(COUNT_SP)
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DATE_COLOR
        textAlign = Paint.Align.CENTER
        textSize = sp(DATE_SP)
    }

    fun setData(points: List<DayPoint>, barColor: Int) {
        this.points = points
        this.barColor = barColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = countPaint.textSize + GAP_DP * density * 2
        val bottom = height - datePaint.textSize - GAP_DP * density * 2
        canvas.drawLine(0f, bottom, width.toFloat(), bottom, basePaint)
        if (points.isEmpty()) {
            return
        }

        val maxCalls = points.maxOf { it.calls }.coerceAtLeast(1)
        val step = width.toFloat() / points.size
        val barWidth = (step * BAR_FRACTION).coerceAtMost(MAX_BAR_DP * density)
        val radius = CORNER_DP * density
        val lastIndex = points.size - 1
        points.forEachIndexed { index, point ->
            val center = step * index + step / 2
            val barHeight = if (point.calls > 0) {
                (point.calls.toFloat() / maxCalls * (bottom - top)).coerceAtLeast(MIN_BAR_DP * density)
            } else {
                0f
            }
            val barTop = bottom - barHeight
            barPaint.color = if (index == lastIndex) barColor else ColorUtils.setAlphaComponent(barColor, FADED_ALPHA)
            if (barHeight > 0) {
                val half = barWidth / 2
                canvas.drawRoundRect(center - half, barTop, center + half, bottom, radius, radius, barPaint)
            }

            canvas.drawText(point.calls.toString(), center, barTop - GAP_DP * density, countPaint)
            canvas.drawText(shortDate(point.date), center, height - GAP_DP * density, datePaint)
        }
    }

    private fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    /** 2026-12-17 becomes 17 Dec. */
    private fun shortDate(iso: String): String {
        val parts = iso.split("-")
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return iso
        val day = parts.getOrNull(2)?.toIntOrNull() ?: return iso
        return "$day ${MONTHS.getOrElse(month - 1) { "" }}"
    }

    private companion object {
        const val DEFAULT_BAR = 0xFF1976D2.toInt()
        const val BASE_COLOR = 0xFFE5E7EB.toInt()
        const val COUNT_COLOR = 0xFF111827.toInt()
        const val DATE_COLOR = 0xFF64748B.toInt()
        const val COUNT_SP = 11f
        const val DATE_SP = 10f
        const val GAP_DP = 4f
        const val BAR_FRACTION = 0.5f
        const val MAX_BAR_DP = 32f
        const val MIN_BAR_DP = 3f
        const val CORNER_DP = 4f
        const val FADED_ALPHA = 110
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}
