package dev.mhayden.autoclicker.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * The draggable start/stop control.
 *
 * Kept deliberately small: it is a live window sitting over other apps, and
 * anything under it can swallow an injected tap (see OverlayController's
 * collision check). Drag and tap are separated by touch slop so moving it out
 * of the way never accidentally starts a run.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context) : View(context) {

    var onTap: (() -> Unit)? = null
    var onDrag: ((dxPx: Int, dyPx: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val countdownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 20f * density
    }
    private val glyphPath = Path()

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false

    /** Null when idle or running; a number during the pre-run countdown. */
    var countdownSeconds: Int? = null
        set(value) {
            field = value
            invalidate()
        }

    var isRunning: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (SIZE_DP * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy)

        backgroundPaint.color = when {
            countdownSeconds != null -> COUNTDOWN_COLOR
            isRunning -> RUNNING_COLOR
            else -> IDLE_COLOR
        }
        canvas.drawCircle(cx, cy, radius, backgroundPaint)

        val seconds = countdownSeconds
        if (seconds != null) {
            val baseline = cy - (countdownPaint.descent() + countdownPaint.ascent()) / 2f
            canvas.drawText(seconds.toString(), cx, baseline, countdownPaint)
            return
        }

        val glyph = radius * 0.42f
        if (isRunning) {
            canvas.drawRect(cx - glyph, cy - glyph, cx + glyph, cy + glyph, glyphPaint)
        } else {
            glyphPath.reset()
            glyphPath.moveTo(cx - glyph * 0.8f, cy - glyph)
            glyphPath.lineTo(cx + glyph, cy)
            glyphPath.lineTo(cx - glyph * 0.8f, cy + glyph)
            glyphPath.close()
            canvas.drawPath(glyphPath, glyphPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging &&
                    (Math.abs(event.rawX - downRawX) > touchSlop ||
                        Math.abs(event.rawY - downRawY) > touchSlop)
                ) {
                    dragging = true
                }
                if (dragging) {
                    onDrag?.invoke(
                        (event.rawX - lastRawX).toInt(),
                        (event.rawY - lastRawY).toInt(),
                    )
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    performClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    private companion object {
        const val SIZE_DP = 56f
        val IDLE_COLOR = Color.argb(235, 38, 50, 56)
        val RUNNING_COLOR = Color.argb(235, 198, 40, 40)
        val COUNTDOWN_COLOR = Color.argb(235, 245, 124, 0)
    }
}
