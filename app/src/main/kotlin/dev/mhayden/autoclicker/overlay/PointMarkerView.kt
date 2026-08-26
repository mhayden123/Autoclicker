package dev.mhayden.autoclicker.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import dev.mhayden.autoclicker.core.Action
import dev.mhayden.autoclicker.core.ClickPoint

/**
 * Full-screen indicator layer showing where taps will land.
 *
 * Its window carries FLAG_NOT_TOUCHABLE, so it can cover a target coordinate
 * without ever swallowing the injected tap. Nothing here may become
 * interactive without revisiting that.
 */
@SuppressLint("ViewConstructor")
class PointMarkerView(context: Context) : View(context) {

    private var points: List<ClickPoint> = emptyList()
    private var activeIndex: Int = -1

    private val density = resources.displayMetrics.density

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = IDLE_COLOR
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IDLE_FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }

    fun setPoints(points: List<ClickPoint>, activeIndex: Int = -1) {
        this.points = points
        this.activeIndex = activeIndex
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = RADIUS_DP * density

        points.forEachIndexed { index, point ->
            val active = index == activeIndex
            ringPaint.color = if (active) ACTIVE_COLOR else IDLE_COLOR
            fillPaint.color = if (active) ACTIVE_FILL else IDLE_FILL

            canvas.drawCircle(point.x, point.y, radius, fillPaint)
            canvas.drawCircle(point.x, point.y, radius, ringPaint)
            // Crosshair, so the exact pixel is unambiguous.
            canvas.drawLine(point.x - radius, point.y, point.x + radius, point.y, ringPaint)
            canvas.drawLine(point.x, point.y - radius, point.x, point.y + radius, ringPaint)

            if (points.size > 1 || point.action is Action.Hold) {
                val label = buildString {
                    if (points.size > 1) append(index + 1)
                    if (point.action is Action.Hold) append(if (isEmpty()) "hold" else " hold")
                }
                canvas.drawText(label, point.x, point.y - radius - 4f * density, labelPaint)
            }
        }
    }

    private companion object {
        const val RADIUS_DP = 16f
        val IDLE_COLOR = Color.argb(220, 77, 182, 172)
        val IDLE_FILL = Color.argb(60, 77, 182, 172)
        val ACTIVE_COLOR = Color.argb(255, 255, 213, 79)
        val ACTIVE_FILL = Color.argb(90, 255, 213, 79)
    }
}
