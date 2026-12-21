package org.fossify.voicerecorder.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import org.fossify.voicerecorder.helpers.DayPoint
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Calls per day as a line with dots over a shaded area, on light grid lines with the call counts on the left and the
 * dates below. One day is selected (the latest at first); tapping another day selects it and reports it through
 * [onSelect].
 */
@Suppress("TooManyFunctions")
class VolumeChartView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    var onSelect: ((Int) -> Unit)? = null

    private var points: List<DayPoint> = emptyList()
    private var lineColor = DEFAULT_LINE
    private var selected = -1
    private val density = resources.displayMetrics.density
    private val plot = RectF()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GRID_COLOR
        strokeWidth = density
    }
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE_DP * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DOT_FILL }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = DOT_STROKE_DP * density
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AXIS_COLOR
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.MONOSPACE
        textSize = sp(AXIS_SP)
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
        textSize = sp(DATE_SP)
    }

    fun setData(points: List<DayPoint>, lineColor: Int) {
        this.points = points
        this.lineColor = lineColor
        select(points.size - 1)
    }

    private fun select(index: Int) {
        if (index !in points.indices) {
            selected = -1
            invalidate()
            return
        }

        selected = index
        invalidate()
        onSelect?.invoke(index)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.isEmpty()) {
            return false
        }

        if (event.action == MotionEvent.ACTION_UP) {
            val nearest = points.indices.minByOrNull { abs(xFor(it) - event.x) } ?: return true
            select(nearest)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        plot.set(LEFT_DP * density, TOP_DP * density, width - RIGHT_DP * density, height - BOTTOM_DP * density)
        val maxValue = niceMax(points.maxOfOrNull { it.calls } ?: 0)
        drawGrid(canvas, maxValue)
        if (points.isEmpty()) {
            return
        }

        drawSelectedBand(canvas)
        drawArea(canvas, maxValue)
        drawLineAndDots(canvas, maxValue)
        drawDates(canvas)
    }

    private fun xFor(index: Int): Float {
        val inner = plot.width() - INSET_DP * density * 2
        val start = plot.left + INSET_DP * density
        return if (points.size <= 1) plot.centerX() else start + inner * index / (points.size - 1)
    }

    private fun yFor(value: Int, maxValue: Int) = plot.bottom - value.toFloat() / maxValue * plot.height()

    /** A rounded top for the y axis: 4, 8, 12 … so the grid lines land on whole numbers. */
    private fun niceMax(value: Int): Int =
        (ceil(value / GRID_STEPS.toDouble()).toInt() * GRID_STEPS).coerceAtLeast(GRID_STEPS)

    private fun drawGrid(canvas: Canvas, maxValue: Int) {
        for (step in 0..GRID_STEPS) {
            val value = maxValue * step / GRID_STEPS
            val y = yFor(value, maxValue)
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint)
            val baseline = y + axisPaint.textSize * LABEL_BASELINE
            canvas.drawText(value.toString(), plot.left - GAP_DP * density, baseline, axisPaint)
        }
    }

    private fun drawSelectedBand(canvas: Canvas) {
        if (selected !in points.indices) {
            return
        }

        val half = if (points.size <= 1) plot.width() / 2 else (xFor(1) - xFor(0)) * BAND_FRACTION / 2
        bandPaint.color = ColorUtils.setAlphaComponent(lineColor, BAND_ALPHA)
        val x = xFor(selected)
        val left = (x - half).coerceAtLeast(plot.left)
        val right = (x + half).coerceAtMost(plot.right)
        canvas.drawRect(left, plot.top, right, plot.bottom, bandPaint)
    }

    private fun drawArea(canvas: Canvas, maxValue: Int) {
        val path = Path()
        path.moveTo(xFor(0), plot.bottom)
        points.forEachIndexed { index, point -> path.lineTo(xFor(index), yFor(point.calls, maxValue)) }
        path.lineTo(xFor(points.size - 1), plot.bottom)
        path.close()
        areaPaint.color = ColorUtils.setAlphaComponent(lineColor, AREA_ALPHA)
        canvas.drawPath(path, areaPaint)
    }

    private fun drawLineAndDots(canvas: Canvas, maxValue: Int) {
        linePaint.color = lineColor
        dotStroke.color = lineColor
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = xFor(index)
            val y = yFor(point.calls, maxValue)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, linePaint)

        points.forEachIndexed { index, point ->
            val x = xFor(index)
            val y = yFor(point.calls, maxValue)
            if (index == selected) {
                dotFill.color = lineColor
                canvas.drawCircle(x, y, SELECTED_DOT_DP * density, dotFill)
            } else {
                dotFill.color = DOT_FILL
                canvas.drawCircle(x, y, DOT_DP * density, dotFill)
                canvas.drawCircle(x, y, DOT_DP * density, dotStroke)
            }
        }
    }

    private fun drawDates(canvas: Canvas) {
        val baseline = height - GAP_DP * density
        points.forEachIndexed { index, point ->
            val isSelected = index == selected
            datePaint.color = if (isSelected) SELECTED_DATE_COLOR else AXIS_COLOR
            datePaint.isFakeBoldText = isSelected
            canvas.drawText(shortDate(point.date), xFor(index), baseline, datePaint)
        }
    }

    private fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private companion object {
        const val DEFAULT_LINE = 0xFF1976D2.toInt()
        const val GRID_COLOR = 0xFFEEF0F4.toInt()
        const val AXIS_COLOR = 0xFF94A3B8.toInt()
        const val SELECTED_DATE_COLOR = 0xFF111827.toInt()
        const val DOT_FILL = 0xFFFFFFFF.toInt()
        const val AXIS_SP = 9f
        const val DATE_SP = 9f
        const val LINE_DP = 2f
        const val DOT_DP = 3.5f
        const val SELECTED_DOT_DP = 5f
        const val DOT_STROKE_DP = 2f
        const val LEFT_DP = 26f
        const val RIGHT_DP = 6f
        const val TOP_DP = 8f
        const val BOTTOM_DP = 22f
        const val INSET_DP = 14f
        const val GAP_DP = 4f
        const val GRID_STEPS = 4
        const val LABEL_BASELINE = 0.33f
        const val AREA_ALPHA = 28
        const val BAND_ALPHA = 20
        const val BAND_FRACTION = 0.6f
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        /** 2026-12-17 becomes 17 Dec. */
        fun shortDate(iso: String): String {
            val parts = iso.split("-")
            val month = parts.getOrNull(1)?.toIntOrNull() ?: return iso
            val day = parts.getOrNull(2)?.toIntOrNull() ?: return iso
            return "$day ${MONTHS.getOrElse(month - 1) { "" }}"
        }
    }

    /** The label of day [index], for example 17 Dec. */
    fun dateLabel(index: Int) = points.getOrNull(index)?.let { shortDate(it.date) }.orEmpty()
}
