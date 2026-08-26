package dev.mhayden.autoclicker.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * Full-screen touch-to-set-coordinate mode.
 *
 * Unlike the marker layer this window *is* touchable, because capturing the
 * tap is the whole point. It is only up while picking.
 */
@SuppressLint("ViewConstructor")
class PointPickerOverlay(
    context: Context,
    private val prompt: String,
    private val onPicked: (x: Float, y: Float) -> Unit,
    private val onCancelled: () -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density

    private val scrimPaint = Paint().apply { color = Color.argb(90, 0, 0, 0) }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 38, 50, 56) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 77, 182, 172)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val cancelRect = RectF()
    private val promptRect = RectF()

    private var pointerX = -1f
    private var pointerY = -1f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        val margin = 16f * density
        val chipHeight = 44f * density
        val radius = 10f * density

        promptRect.set(margin, margin, width - margin, margin + chipHeight)
        canvas.drawRoundRect(promptRect, radius, radius, chipPaint)
        canvas.drawText(prompt, promptRect.centerX(), textBaseline(promptRect), textPaint)

        val cancelWidth = 120f * density
        cancelRect.set(
            (width - cancelWidth) / 2f,
            height - margin - chipHeight,
            (width + cancelWidth) / 2f,
            height - margin,
        )
        canvas.drawRoundRect(cancelRect, radius, radius, chipPaint)
        canvas.drawText("Cancel", cancelRect.centerX(), textBaseline(cancelRect), textPaint)

        if (pointerX >= 0f) {
            val size = 22f * density
            canvas.drawCircle(pointerX, pointerY, size, crosshairPaint)
            canvas.drawLine(pointerX - size, pointerY, pointerX + size, pointerY, crosshairPaint)
            canvas.drawLine(pointerX, pointerY - size, pointerX, pointerY + size, crosshairPaint)
        }
    }

    private fun textBaseline(rect: RectF): Float =
        rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                pointerX = event.x
                pointerY = event.y
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                val x = event.x
                val y = event.y
                if (cancelRect.contains(x, y) || promptRect.contains(x, y)) {
                    onCancelled()
                } else {
                    onPicked(x, y)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                onCancelled()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
