package dev.mhayden.autoclicker.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A tap is just a very short hold, so both carry a duration and share one code path. */
@Serializable
sealed interface Action {
    /** Total time the pointer stays down, in milliseconds. Always >= 1. */
    val durationMs: Long

    @Serializable
    @SerialName("tap")
    data class Tap(override val durationMs: Long = DEFAULT_TAP_DURATION_MS) : Action {
        init {
            require(durationMs >= 1) { "tap durationMs must be >= 1, was $durationMs" }
        }
    }

    @Serializable
    @SerialName("hold")
    data class Hold(override val durationMs: Long) : Action {
        init {
            require(durationMs >= 1) { "hold durationMs must be >= 1, was $durationMs" }
        }
    }
}

@Serializable
sealed interface Repeat {
    @Serializable
    @SerialName("forever")
    data object Forever : Repeat

    /** [times] complete passes over every point in the profile. */
    @Serializable
    @SerialName("count")
    data class Count(val times: Int) : Repeat {
        init {
            require(times >= 1) { "repeat count must be >= 1, was $times" }
        }
    }
}

/**
 * Optional randomisation. [positionPx] is applied as a uniform offset in
 * `[-positionPx, +positionPx]` on each axis; [timeMs] likewise on each
 * inter-point delay. Both zero means "exactly on the dot, exactly on time".
 */
@Serializable
data class Jitter(
    val positionPx: Float = 0f,
    val timeMs: Long = 0L,
) {
    init {
        require(positionPx >= 0f) { "jitter positionPx must be >= 0, was $positionPx" }
        require(timeMs >= 0L) { "jitter timeMs must be >= 0, was $timeMs" }
    }
}

/** One point in the sequence: where to press, how long, and how long to wait afterwards. */
@Serializable
data class ClickPoint(
    val x: Float,
    val y: Float,
    val action: Action = Action.Tap(),
    val delayAfterMs: Long = DEFAULT_DELAY_AFTER_MS,
) {
    init {
        require(x >= 0f && y >= 0f) { "point must be on screen, was ($x, $y)" }
        require(delayAfterMs >= 0L) { "delayAfterMs must be >= 0, was $delayAfterMs" }
    }
}

/**
 * A complete run configuration. A single-element [points] list is the plain
 * autoclicker case; more than one makes it a sequence.
 */
@Serializable
data class ClickProfile(
    val name: String = "Default",
    val points: List<ClickPoint> = emptyList(),
    val startDelayMs: Long = DEFAULT_START_DELAY_MS,
    val repeat: Repeat = Repeat.Forever,
    val jitter: Jitter? = null,
    /** Safety cap applied even to [Repeat.Forever]. Null disables it - do not do that lightly. */
    val autoStopAfterMs: Long? = DEFAULT_AUTO_STOP_MS,
) {
    init {
        require(startDelayMs >= 0L) { "startDelayMs must be >= 0, was $startDelayMs" }
        require(autoStopAfterMs == null || autoStopAfterMs >= 1L) {
            "autoStopAfterMs must be >= 1 or null, was $autoStopAfterMs"
        }
    }

    /** A profile with no points is storable but not runnable. */
    val isRunnable: Boolean get() = points.isNotEmpty()
}

const val DEFAULT_TAP_DURATION_MS: Long = 50L
const val DEFAULT_DELAY_AFTER_MS: Long = 1_000L
const val DEFAULT_START_DELAY_MS: Long = 3_000L
const val DEFAULT_AUTO_STOP_MS: Long = 30L * 60L * 1_000L
