package org.fossify.voicerecorder.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import org.fossify.voicerecorder.helpers.DayPoint

/** Daily call volume as bars, the average score as a line, and a dashed line for the target score. */
class TrendChartView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private var points: List<DayPoint> = emptyList()
    private var target = 0.0
    private var lineColor = DEFAULT_LINE
    private val density = resources.displayMetrics.density
    private val plot = RectF()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GRID_COLOR
        strokeWidth = density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BAR_COLOR }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE_WIDTH_DP * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = TARGET_COLOR
        strokeWidth = density
        pathEffect = DashPathEffect(floatArrayOf(DASH_DP * density, DASH_DP * density), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT_COLOR
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP, resources.displayMetrics)
    }

    fun setData(points: List<DayPoint>, target: Double, lineColor: Int) {
        this.points = points
        this.target = target
        this.lineColor = lineColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        plot.set(LEFT_DP * density, TOP_DP * density, width - RIGHT_DP * density, height - BOTTOM_DP * density)
        drawGrid(canvas)
        if (points.isEmpty()) {
            return
        }

        drawBars(canvas)
        drawTarget(canvas)
        drawScoreLine(canvas)
        drawDates(canvas)
    }

    private fun yFor(score: Double): Float {
        val fraction = (score.coerceIn(0.0, MAX_SCORE) / MAX_SCORE).toFloat()
        return plot.bottom - fraction * plot.height()
    }

    private fun xFor(index: Int): Float {
        val step = plot.width() / points.size
        return plot.left + step * index + step / 2
    }

    private fun drawGrid(canvas: Canvas) {
        textPaint.textAlign = Paint.Align.RIGHT
        for (value in listOf(0.0, MID_SCORE, MAX_SCORE)) {
            val y = yFor(value)
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint)
            val baseline = y + textPaint.textSize * LABEL_BASELINE
            canvas.drawText(value.toInt().toString(), plot.left - GAP_DP * density, baseline, textPaint)
        }
    }

    private fun drawBars(canvas: Canvas) {
        val maxCalls = points.maxOf { it.calls }.coerceAtLeast(1)
        val step = plot.width() / points.size
        val barWidth = (step * BAR_FRACTION).coerceAtMost(MAX_BAR_DP * density)
        points.forEachIndexed { index, point ->
            if (point.calls > 0) {
                val height = point.calls.toFloat() / maxCalls * plot.height() * BAR_AREA
                val x = xFor(index)
                canvas.drawRoundRect(
                    x - barWidth / 2, plot.bottom - height, x + barWidth / 2, plot.bottom,
                    density, density, barPaint
                )
            }
        }
    }

    private fun drawTarget(canvas: Canvas) {
        if (target <= 0) {
            return
        }

        val y = yFor(target)
        canvas.drawLine(plot.left, y, plot.right, y, targetPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = TARGET_COLOR
        canvas.drawText("${target.toInt()}%", plot.right, y - GAP_DP * density, textPaint)
        textPaint.color = TEXT_COLOR
    }

    private fun drawScoreLine(canvas: Canvas) {
        linePaint.color = lineColor
        dotPaint.color = lineColor
        val path = Path()
        var drawing = false
        points.forEachIndexed { index, point ->
            val score = point.score
            if (score == null) {
                drawing = false
                return@forEachIndexed
            }

            val x = xFor(index)
            val y = yFor(score)
            if (drawing) path.lineTo(x, y) else path.moveTo(x, y)
            drawing = true
        }
        canvas.drawPath(path, linePaint)
        points.forEachIndexed { index, point ->
            point.score?.let { canvas.drawCircle(xFor(index), yFor(it), DOT_DP * density, dotPaint) }
        }
    }

    private fun drawDates(canvas: Canvas) {
        textPaint.textAlign = Paint.Align.CENTER
        val last = points.size - 1
        for (index in listOf(0, last / 2, last).distinct()) {
            canvas.drawText(shortDate(points[index].date), xFor(index), height - GAP_DP * density, textPaint)
        }
    }

    /** 2026-12-17 becomes 17 Dec. */
    private fun shortDate(iso: String): String {
        val parts = iso.split("-")
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return iso
        val day = parts.getOrNull(2)?.toIntOrNull() ?: return iso
        return "$day ${MONTHS.getOrElse(month - 1) { "" }}"
    }

    private companion object {
        const val DEFAULT_LINE = 0xFF1976D2.toInt()
        const val GRID_COLOR = 0xFFEEF0F4.toInt()
        const val BAR_COLOR = 0xFFCBD5E1.toInt()
        const val TARGET_COLOR = 0xFF16A34A.toInt()
        const val TEXT_COLOR = 0xFF94A3B8.toInt()
        const val TEXT_SP = 9f
        const val LINE_WIDTH_DP = 2f
        const val DASH_DP = 4f
        const val DOT_DP = 3f
        const val LEFT_DP = 28f
        const val RIGHT_DP = 8f
        const val TOP_DP = 8f
        const val BOTTOM_DP = 22f
        const val GAP_DP = 4f
        const val MAX_SCORE = 100.0
        const val MID_SCORE = 50.0
        const val LABEL_BASELINE = 0.33f
        const val BAR_FRACTION = 0.5f
        const val MAX_BAR_DP = 14f
        const val BAR_AREA = 0.35f
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}
