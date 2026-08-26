package dev.mhayden.autoclicker.core

import kotlin.random.Random

/**
 * One gesture chunk to hand to `dispatchGesture`.
 *
 * A hold longer than the platform's max gesture duration is emitted as several
 * chunks: the first has [continuesPrevious] false, every later one true. Every
 * chunk except the last has [willContinue] true. The dispatcher must translate
 * [continuesPrevious] into `previousStroke.continueStroke(...)` - building a
 * fresh StrokeDescription instead releases the press.
 */
data class GestureSpec(
    val x: Float,
    val y: Float,
    val durationMs: Long,
    val continuesPrevious: Boolean,
    val willContinue: Boolean,
)

enum class StopReason {
    /** A finite [Repeat.Count] ran to completion. */
    COMPLETED,

    /** [ClickProfile.autoStopAfterMs] elapsed. */
    AUTO_STOP,

    /** [ClickScheduler.stop] was called. */
    STOPPED_BY_USER,

    /**
     * The platform cancelled a gesture. Mid-hold this means the press was
     * dropped; we stop rather than retry, so failures are visible.
     */
    GESTURE_FAILED,
}

sealed interface Command {
    /**
     * Dispatch [gesture] when the clock reaches [atElapsedMs]. The caller waits
     * `atElapsedMs - now` (floored at zero) - never a fixed interval, or the
     * run drifts.
     */
    data class Dispatch(val gesture: GestureSpec, val atElapsedMs: Long) : Command

    data class Finish(val reason: StopReason) : Command
}

/**
 * Decides what to dispatch and when. Pure Kotlin with an injected clock and an
 * injected [Random], so every rule here is unit-testable without a device.
 *
 * The caller drives it from gesture callbacks, never from an independent timer:
 * `start` once, then [onGestureCompleted] / [onGestureCancelled] for each
 * result, dispatching whatever [Command] comes back. Time is supplied by the
 * caller (on Android, `SystemClock.elapsedRealtime()`); this class never reads
 * a clock itself.
 */
class ClickScheduler(
    private val profile: ClickProfile,
    private val maxGestureDurationMs: Long,
    private val random: Random = Random.Default,
    /**
     * If the run falls further behind its ideal timeline than this, resync to
     * "now" instead of firing a burst of catch-up gestures.
     */
    private val maxCatchUpMs: Long = DEFAULT_MAX_CATCH_UP_MS,
) {
    init {
        require(profile.isRunnable) { "profile has no points to click" }
        require(maxGestureDurationMs >= 1) {
            "maxGestureDurationMs must be >= 1, was $maxGestureDurationMs"
        }
        require(maxCatchUpMs >= 0) { "maxCatchUpMs must be >= 0, was $maxCatchUpMs" }
    }

    private var running = false
    private var startedAtMs = 0L

    /** Index of the point currently being pressed (or about to be). */
    private var pointIndex = 0

    /** Completed passes over the whole point list. */
    private var completedPasses = 0

    /**
     * Ideal dispatch time for the current point, advanced by nominal durations
     * rather than by observed ones. This is the drift correction: a gesture
     * that overran shortens the next wait instead of pushing the whole run late.
     */
    private var nextDispatchAtMs = 0L

    /** Un-dispatched remainder of the hold in progress, in milliseconds. */
    private var remainingHoldMs = 0L

    private var currentX = 0f
    private var currentY = 0f

    val isRunning: Boolean get() = running

    /** Passes completed so far; exposed for progress reporting and tests. */
    val passesCompleted: Int get() = completedPasses

    /** Index of the point being pressed right now, for highlighting its marker. */
    val currentPointIndex: Int get() = pointIndex

    fun start(nowMs: Long): Command {
        running = true
        startedAtMs = nowMs
        pointIndex = 0
        completedPasses = 0
        remainingHoldMs = 0L
        nextDispatchAtMs = nowMs + profile.startDelayMs
        return beginPoint(nowMs)
    }

    fun stop() {
        running = false
        remainingHoldMs = 0L
    }

    fun onGestureCompleted(nowMs: Long): Command {
        if (!running) return Command.Finish(StopReason.STOPPED_BY_USER)

        // Mid-hold: keep the pointer down by chaining the next chunk immediately.
        // Any gap here releases the press, so this never waits.
        if (remainingHoldMs > 0L) {
            val chunk = minOf(remainingHoldMs, maxGestureDurationMs)
            remainingHoldMs -= chunk
            return Command.Dispatch(
                GestureSpec(
                    x = currentX,
                    y = currentY,
                    durationMs = chunk,
                    continuesPrevious = true,
                    willContinue = remainingHoldMs > 0L,
                ),
                atElapsedMs = nowMs,
            )
        }

        return advanceToNextPoint(nowMs)
    }

    /**
     * A cancelled gesture is treated as a hard failure, mid-hold or not: the
     * press may have been dropped, and silently retrying is how an autoclicker
     * ends up looking broken instead of failing loudly.
     */
    fun onGestureCancelled(nowMs: Long): Command {
        val reason = if (!running) StopReason.STOPPED_BY_USER else StopReason.GESTURE_FAILED
        stop()
        return Command.Finish(reason)
    }

    private fun advanceToNextPoint(nowMs: Long): Command {
        val finishedPoint = profile.points[pointIndex]

        // Advance the ideal timeline by nominal values only.
        nextDispatchAtMs += finishedPoint.action.durationMs + jitteredDelay(finishedPoint.delayAfterMs)

        pointIndex++
        if (pointIndex >= profile.points.size) {
            pointIndex = 0
            completedPasses++
            val repeat = profile.repeat
            if (repeat is Repeat.Count && completedPasses >= repeat.times) {
                stop()
                return Command.Finish(StopReason.COMPLETED)
            }
        }

        // Fallen too far behind to catch up honestly - resync rather than burst.
        if (nowMs - nextDispatchAtMs > maxCatchUpMs) {
            nextDispatchAtMs = nowMs
        }

        return beginPoint(nowMs)
    }

    /** Prepares the first (possibly only) chunk of the point at [pointIndex]. */
    private fun beginPoint(nowMs: Long): Command {
        if (!running) return Command.Finish(StopReason.STOPPED_BY_USER)

        val cap = profile.autoStopAfterMs
        if (cap != null) {
            // Check the scheduled time too, so we never start a gesture that
            // would run past the cap.
            val elapsedAtDispatch = maxOf(nowMs, nextDispatchAtMs) - startedAtMs
            if (elapsedAtDispatch >= cap) {
                stop()
                return Command.Finish(StopReason.AUTO_STOP)
            }
        }

        val point = profile.points[pointIndex]
        currentX = jitteredCoordinate(point.x)
        currentY = jitteredCoordinate(point.y)

        val total = point.action.durationMs
        val chunk = minOf(total, maxGestureDurationMs)
        remainingHoldMs = total - chunk

        return Command.Dispatch(
            GestureSpec(
                x = currentX,
                y = currentY,
                durationMs = chunk,
                continuesPrevious = false,
                willContinue = remainingHoldMs > 0L,
            ),
            atElapsedMs = nextDispatchAtMs,
        )
    }

    private fun jitteredCoordinate(value: Float): Float {
        val spread = profile.jitter?.positionPx ?: 0f
        if (spread <= 0f) return value
        val offset = (random.nextDouble() * 2.0 - 1.0) * spread
        return (value + offset).toFloat().coerceAtLeast(0f)
    }

    private fun jitteredDelay(delayMs: Long): Long {
        val spread = profile.jitter?.timeMs ?: 0L
        if (spread <= 0L) return delayMs
        val offset = random.nextLong(-spread, spread + 1)
        return (delayMs + offset).coerceAtLeast(0L)
    }

    companion object {
        const val DEFAULT_MAX_CATCH_UP_MS: Long = 1_000L
    }
}

/**
 * Splits a press of [totalMs] into chunks no longer than [maxMs].
 *
 * Split out from the scheduler because the boundary cases are the easiest thing
 * in this project to get subtly wrong: an exact multiple must not produce a
 * trailing zero-length chunk, which the platform rejects.
 */
fun chunkDurations(totalMs: Long, maxMs: Long): List<Long> {
    require(totalMs >= 1) { "totalMs must be >= 1, was $totalMs" }
    require(maxMs >= 1) { "maxMs must be >= 1, was $maxMs" }

    val whole = totalMs / maxMs
    val remainder = totalMs % maxMs
    return buildList(whole.toInt() + 1) {
        repeat(whole.toInt()) { add(maxMs) }
        if (remainder > 0L) add(remainder)
    }
}
