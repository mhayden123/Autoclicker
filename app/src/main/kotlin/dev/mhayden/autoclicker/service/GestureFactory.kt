package dev.mhayden.autoclicker.service

import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import dev.mhayden.autoclicker.core.GestureSpec

/** A stroke plus the gesture wrapping it. The stroke is kept so the next chunk can continue it. */
data class BuiltGesture(
    val stroke: StrokeDescription,
    val description: GestureDescription,
)

/**
 * Turns a [GestureSpec] into something `dispatchGesture` accepts.
 *
 * Two platform details drive the shape of this class:
 *  - A Path with only `moveTo` has no contour and is rejected, so every path
 *    gets a `lineTo`. Some devices also reject the resulting zero-length
 *    contour, so the first rejection permanently switches to a 1 px offset.
 *  - A press longer than [maxGestureDurationMs] must be continued with
 *    `continueStroke` on the *previous* stroke object. Building a fresh
 *    StrokeDescription instead releases the press.
 */
class GestureFactory {

    /** Set once the platform tells us which path shape it will accept. */
    private var acceptedOffsetPx: Float? = null

    /** Queried at runtime rather than hardcoded; it is currently 60 s but that is not a promise. */
    fun maxGestureDurationMs(): Long = GestureDescription.getMaxGestureDuration()

    fun build(spec: GestureSpec, previous: StrokeDescription?): BuiltGesture {
        require(!spec.continuesPrevious || previous != null) {
            "continuation chunk dispatched with no previous stroke to continue"
        }

        val candidates = acceptedOffsetPx?.let { listOf(it) } ?: listOf(0f, FALLBACK_OFFSET_PX)
        var lastFailure: IllegalArgumentException? = null

        for (offset in candidates) {
            try {
                val path = pathFor(spec.x, spec.y, offset)
                val stroke = if (spec.continuesPrevious) {
                    previous!!.continueStroke(path, 0L, spec.durationMs, spec.willContinue)
                } else {
                    StrokeDescription(path, 0L, spec.durationMs, spec.willContinue)
                }
                acceptedOffsetPx = offset
                return BuiltGesture(
                    stroke = stroke,
                    description = GestureDescription.Builder().addStroke(stroke).build(),
                )
            } catch (failure: IllegalArgumentException) {
                lastFailure = failure
            }
        }

        throw lastFailure ?: IllegalArgumentException("could not build a gesture for $spec")
    }

    private fun pathFor(x: Float, y: Float, offsetPx: Float): Path = Path().apply {
        moveTo(x, y)
        lineTo(x + offsetPx, y)
    }

    private companion object {
        const val FALLBACK_OFFSET_PX = 1f
    }
}
