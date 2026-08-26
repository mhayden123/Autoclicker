package dev.mhayden.autoclicker.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.WindowManager
import dev.mhayden.autoclicker.core.ClickPoint

/**
 * Owns every window this app puts over other apps.
 *
 * All windows are TYPE_ACCESSIBILITY_OVERLAY, added from the accessibility
 * service. That type needs no draw-over-other-apps permission, which is why
 * the manifest can omit SYSTEM_ALERT_WINDOW entirely.
 *
 * Must be used from the main thread.
 */
class OverlayController(private val context: Context) {

    private val windowManager = requireNotNull(context.getSystemService(WindowManager::class.java))

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var markers: PointMarkerView? = null
    private var picker: PointPickerOverlay? = null

    val isBubbleShown: Boolean get() = bubble != null

    // ---------------------------------------------------------------- bubble

    fun showBubble(onTap: () -> Unit) {
        if (bubble != null) return

        val metrics = windowManager.currentWindowMetrics.bounds
        val view = BubbleView(context)
        val params = layoutParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            touchable = true,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = metrics.width() - (BUBBLE_SIZE_DP * context.resources.displayMetrics.density).toInt() -
                (MARGIN_DP * context.resources.displayMetrics.density).toInt()
            y = metrics.height() / 3
        }

        view.onTap = onTap
        view.onDrag = { dx, dy -> moveBubbleBy(dx, dy) }

        windowManager.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    fun hideBubble() {
        bubble?.let { windowManager.removeViewImmediate(it) }
        bubble = null
        bubbleParams = null
    }

    fun updateBubble(isRunning: Boolean, countdownSeconds: Int? = null) {
        bubble?.let {
            it.isRunning = isRunning
            it.countdownSeconds = countdownSeconds
        }
    }

    private fun moveBubbleBy(dxPx: Int, dyPx: Int) {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val metrics = windowManager.currentWindowMetrics.bounds

        params.x = (params.x + dxPx).coerceIn(0, (metrics.width() - view.width).coerceAtLeast(0))
        params.y = (params.y + dyPx).coerceIn(0, (metrics.height() - view.height).coerceAtLeast(0))
        windowManager.updateViewLayout(view, params)
    }

    /** Screen-space bounds of the bubble, or null when it is not shown or not yet laid out. */
    fun bubbleBounds(): Rect? {
        val view = bubble ?: return null
        val params = bubbleParams ?: return null
        if (view.width == 0 || view.height == 0) return null
        return Rect(params.x, params.y, params.x + view.width, params.y + view.height)
    }

    /**
     * Moves the bubble off any coordinate the run is about to tap.
     *
     * Injected gestures go to whatever window sits under the coordinate, so a
     * bubble parked on a target point silently eats the tap. Called once at run
     * start rather than per gesture, which keeps the bubble usable as a stop
     * control throughout the run.
     *
     * Returns true if the bubble had to be moved.
     */
    fun moveBubbleClearOf(points: List<ClickPoint>, paddingPx: Int = 0): Boolean {
        val view = bubble ?: return false
        val params = bubbleParams ?: return false
        if (points.none { hitsBubble(it, paddingPx) }) return false

        val metrics = windowManager.currentWindowMetrics.bounds
        val margin = (MARGIN_DP * context.resources.displayMetrics.density).toInt()
        val candidates = listOf(
            margin to margin,
            metrics.width() - view.width - margin to margin,
            margin to metrics.height() - view.height - margin,
            metrics.width() - view.width - margin to metrics.height() - view.height - margin,
            metrics.width() / 2 - view.width / 2 to margin,
        )

        val original = params.x to params.y
        for ((x, y) in candidates) {
            params.x = x.coerceAtLeast(0)
            params.y = y.coerceAtLeast(0)
            if (points.none { hitsBubble(it, paddingPx) }) {
                windowManager.updateViewLayout(view, params)
                return true
            }
        }

        // Every corner collides (a profile covering the screen). Put it back and
        // let the caller decide; the run will report a swallowed tap loudly.
        params.x = original.first
        params.y = original.second
        return false
    }

    private fun hitsBubble(point: ClickPoint, paddingPx: Int): Boolean {
        val bounds = bubbleBounds() ?: return false
        val padded = Rect(bounds).apply { inset(-paddingPx, -paddingPx) }
        return padded.contains(point.x.toInt(), point.y.toInt())
    }

    /**
     * Makes the bubble ignore touches, so an injected tap underneath reaches
     * the app instead of the overlay. Last-resort mitigation, applied only
     * around a dispatch: while untouchable, the bubble cannot stop the run.
     */
    fun setBubbleTouchable(touchable: Boolean) {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val updated = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (updated == params.flags) return
        params.flags = updated
        windowManager.updateViewLayout(view, params)
    }

    // --------------------------------------------------------------- markers

    private var markerPoints: List<ClickPoint> = emptyList()

    /** Creates, updates, or tears down the indicator layer to match [points]. */
    fun setMarkers(points: List<ClickPoint>, activeIndex: Int = -1) {
        markerPoints = points
        if (points.isEmpty()) {
            hideMarkers()
            return
        }
        val view = markers ?: PointMarkerView(context).also {
            windowManager.addView(
                it,
                layoutParams(
                    width = WindowManager.LayoutParams.MATCH_PARENT,
                    height = WindowManager.LayoutParams.MATCH_PARENT,
                    touchable = false,
                ),
            )
            markers = it
        }
        view.setPoints(points, activeIndex)
    }

    /** Highlights the point currently being pressed, leaving the set unchanged. */
    fun setActiveMarker(index: Int) {
        if (markerPoints.isEmpty()) return
        markers?.setPoints(markerPoints, index)
    }

    fun hideMarkers() {
        markers?.let { windowManager.removeViewImmediate(it) }
        markers = null
    }

    // ---------------------------------------------------------------- picker

    fun showPointPicker(prompt: String, onPicked: (Float, Float) -> Unit) {
        if (picker != null) return
        val view = PointPickerOverlay(
            context = context,
            prompt = prompt,
            onPicked = { x, y ->
                hidePointPicker()
                onPicked(x, y)
            },
            onCancelled = { hidePointPicker() },
        )
        windowManager.addView(
            view,
            layoutParams(
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.MATCH_PARENT,
                touchable = true,
            ),
        )
        picker = view
    }

    fun hidePointPicker() {
        picker?.let { windowManager.removeViewImmediate(it) }
        picker = null
    }

    val isPicking: Boolean get() = picker != null

    // ----------------------------------------------------------------- teardown

    fun removeAll() {
        hidePointPicker()
        hideMarkers()
        hideBubble()
    }

    private fun layoutParams(
        width: Int,
        height: Int,
        touchable: Boolean,
    ) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        buildFlags(touchable),
        PixelFormat.TRANSLUCENT,
    ).apply {
        // Span system bars and cutouts so view coordinates equal screen
        // coordinates - the coordinates we later hand to dispatchGesture.
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun buildFlags(touchable: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private companion object {
        const val BUBBLE_SIZE_DP = 56f
        const val MARGIN_DP = 12f
    }
}
