package dev.mhayden.autoclicker.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One dispatch as the simulated device saw it. */
private data class Dispatched(
    val scheduledAtMs: Long,
    val actualAtMs: Long,
    val gesture: GestureSpec,
)

/**
 * Drives a [ClickScheduler] the way the accessibility service does - chaining
 * from the completion callback - against a fake clock.
 *
 * [gestureOverheadMs] simulates a device where each gesture takes longer than
 * its nominal duration; that is what produces drift on a naive fixed-rate loop.
 */
private class FakeRun(
    profile: ClickProfile,
    maxGestureDurationMs: Long = 60_000L,
    random: Random = Random(20260826),
    private val gestureOverheadMs: Long = 0L,
) {
    var now: Long = 0L
        private set

    val scheduler = ClickScheduler(profile, maxGestureDurationMs, random)
    val dispatches = mutableListOf<Dispatched>()
    var stopReason: StopReason? = null
        private set

    /** Runs until the scheduler finishes or [maxDispatches] gestures have gone out. */
    fun run(maxDispatches: Int = 50): FakeRun {
        var command = scheduler.start(now)
        while (dispatches.size < maxDispatches) {
            when (command) {
                is Command.Finish -> {
                    stopReason = command.reason
                    return this
                }

                is Command.Dispatch -> {
                    // The service waits until the scheduled time, never longer.
                    now = maxOf(now, command.atElapsedMs)
                    dispatches += Dispatched(command.atElapsedMs, now, command.gesture)
                    // The gesture itself takes its duration, plus device overhead.
                    now += command.gesture.durationMs + gestureOverheadMs
                    command = scheduler.onGestureCompleted(now)
                }
            }
        }
        return this
    }

    fun actualTimes(): List<Long> = dispatches.map { it.actualAtMs }

    fun gaps(): List<Long> = actualTimes().zipWithNext { a, b -> b - a }
}

private fun profileOf(
    vararg points: ClickPoint,
    startDelayMs: Long = 0L,
    repeat: Repeat = Repeat.Forever,
    jitter: Jitter? = null,
    autoStopAfterMs: Long? = null,
) = ClickProfile(
    name = "test",
    points = points.toList(),
    startDelayMs = startDelayMs,
    repeat = repeat,
    jitter = jitter,
    autoStopAfterMs = autoStopAfterMs,
)

class ClickSchedulerTest {

    @Test
    fun `taps land at the configured interval`() {
        val run = FakeRun(
            profileOf(ClickPoint(x = 100f, y = 200f, action = Action.Tap(50), delayAfterMs = 50)),
        ).run(maxDispatches = 10)

        // 50 ms press + 50 ms gap = a 100 ms cycle, starting immediately.
        assertEquals(listOf(0L, 100L, 200L, 300L, 400L, 500L, 600L, 700L, 800L, 900L), run.actualTimes())
    }

    @Test
    fun `start delay is honoured before the first tap`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 1f, y = 1f, action = Action.Tap(50), delayAfterMs = 50),
                startDelayMs = 3_000L,
            ),
        ).run(maxDispatches = 3)

        assertEquals(listOf(3_000L, 3_100L, 3_200L), run.actualTimes())
    }

    @Test
    fun `slow gestures do not accumulate drift`() {
        // The failure this guards against: a 100 ms cycle where each gesture
        // secretly costs 15 ms extra becomes a 115 ms cycle under a naive loop.
        val run = FakeRun(
            profileOf(ClickPoint(x = 5f, y = 5f, action = Action.Tap(50), delayAfterMs = 50)),
            gestureOverheadMs = 15L,
        ).run(maxDispatches = 20)

        assertTrue(run.gaps().all { it == 100L }, "expected every gap to stay 100 ms, got ${run.gaps()}")
        // Over 20 taps a 15 ms-per-cycle drift would put the last tap 285 ms late.
        assertEquals(1_900L, run.actualTimes().last())
    }

    @Test
    fun `run resyncs instead of bursting when it falls too far behind`() {
        // Overhead far larger than the cycle: the run can never keep up, so it
        // must track "now" rather than queue an ever-growing catch-up backlog.
        val run = FakeRun(
            profileOf(ClickPoint(x = 5f, y = 5f, action = Action.Tap(50), delayAfterMs = 50)),
            gestureOverheadMs = 5_000L,
        ).run(maxDispatches = 6)

        assertTrue(
            run.gaps().all { it >= 5_000L },
            "expected no catch-up burst, gaps were ${run.gaps()}",
        )
    }

    @Test
    fun `multi point sequences cycle through every point in order`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 10f, y = 10f, action = Action.Tap(10), delayAfterMs = 90),
                ClickPoint(x = 20f, y = 20f, action = Action.Tap(10), delayAfterMs = 190),
            ),
        ).run(maxDispatches = 4)

        assertEquals(listOf(10f, 20f, 10f, 20f), run.dispatches.map { it.gesture.x })
        // 10+90 = 100 to the second point, then 10+190 = 200 back to the first.
        assertEquals(listOf(0L, 100L, 300L, 400L), run.actualTimes())
    }

    @Test
    fun `finite repeat counts complete passes not taps`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 1f, y = 1f, action = Action.Tap(10), delayAfterMs = 10),
                ClickPoint(x = 2f, y = 2f, action = Action.Tap(10), delayAfterMs = 10),
                repeat = Repeat.Count(3),
            ),
        ).run()

        assertEquals(6, run.dispatches.size, "3 passes over 2 points")
        assertEquals(StopReason.COMPLETED, run.stopReason)
        assertEquals(3, run.scheduler.passesCompleted)
        assertFalse(run.scheduler.isRunning)
    }

    @Test
    fun `auto stop halts a forever run and never starts a gesture past the cap`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 1f, y = 1f, action = Action.Tap(50), delayAfterMs = 50),
                repeat = Repeat.Forever,
                autoStopAfterMs = 1_000L,
            ),
        ).run(maxDispatches = 100)

        assertEquals(StopReason.AUTO_STOP, run.stopReason)
        assertTrue(
            run.dispatches.all { it.actualAtMs < 1_000L },
            "a gesture was dispatched at or past the cap: ${run.actualTimes()}",
        )
        assertEquals(10, run.dispatches.size)
    }

    @Test
    fun `a hold shorter than the platform cap is a single gesture`() {
        val run = FakeRun(
            profileOf(ClickPoint(x = 7f, y = 8f, action = Action.Hold(5_000), delayAfterMs = 0)),
            maxGestureDurationMs = 60_000L,
        ).run(maxDispatches = 1)

        val only = run.dispatches.single().gesture
        assertEquals(5_000L, only.durationMs)
        assertFalse(only.willContinue)
        assertFalse(only.continuesPrevious)
    }

    @Test
    fun `a 90 second hold chains across the max duration boundary without releasing`() {
        val run = FakeRun(
            profileOf(ClickPoint(x = 7f, y = 8f, action = Action.Hold(90_000), delayAfterMs = 0)),
            maxGestureDurationMs = 60_000L,
        ).run(maxDispatches = 2)

        val (first, second) = run.dispatches.map { it.gesture }

        assertEquals(60_000L, first.durationMs)
        assertTrue(first.willContinue, "first chunk must keep the pointer down")
        assertFalse(first.continuesPrevious)

        assertEquals(30_000L, second.durationMs)
        assertFalse(second.willContinue, "final chunk must release")
        assertTrue(second.continuesPrevious, "final chunk must continue the existing stroke")

        // Continuations go out the instant the previous chunk completes; any
        // wait between them releases the press.
        assertEquals(60_000L, run.dispatches[1].actualAtMs)
        assertEquals(run.dispatches[1].scheduledAtMs, run.dispatches[1].actualAtMs)

        // The whole hold stays on one coordinate.
        assertEquals(first.x, second.x)
        assertEquals(first.y, second.y)
    }

    @Test
    fun `a cancelled gesture fails the run loudly instead of retrying`() {
        val scheduler = ClickScheduler(
            profileOf(ClickPoint(x = 1f, y = 1f, action = Action.Hold(90_000))),
            maxGestureDurationMs = 60_000L,
        )
        scheduler.start(0L)

        val command = scheduler.onGestureCancelled(60_000L)

        assertEquals(Command.Finish(StopReason.GESTURE_FAILED), command)
        assertFalse(scheduler.isRunning)
    }

    @Test
    fun `stopping mid run finishes on the next callback`() {
        val scheduler = ClickScheduler(
            profileOf(ClickPoint(x = 1f, y = 1f, action = Action.Tap(50), delayAfterMs = 50)),
            maxGestureDurationMs = 60_000L,
        )
        scheduler.start(0L)
        scheduler.stop()

        assertEquals(Command.Finish(StopReason.STOPPED_BY_USER), scheduler.onGestureCompleted(50L))
    }

    @Test
    fun `jitter keeps positions and delays inside their configured bounds`() {
        val x = 500f
        val y = 900f
        val spreadPx = 8f
        val spreadMs = 20L
        val run = FakeRun(
            profileOf(
                ClickPoint(x = x, y = y, action = Action.Tap(10), delayAfterMs = 100),
                jitter = Jitter(positionPx = spreadPx, timeMs = spreadMs),
            ),
        ).run(maxDispatches = 200)

        run.dispatches.forEach {
            assertTrue(it.gesture.x in (x - spreadPx)..(x + spreadPx), "x out of bounds: ${it.gesture.x}")
            assertTrue(it.gesture.y in (y - spreadPx)..(y + spreadPx), "y out of bounds: ${it.gesture.y}")
        }

        // Cycle is 10 ms press + 100 ms gap, so gaps live in [90, 130].
        run.gaps().forEach {
            assertTrue(it in 90L..130L, "gap out of bounds: $it")
        }

        // Sanity: jitter is actually varying things, not silently disabled.
        assertTrue(run.dispatches.map { it.gesture.x }.distinct().size > 1)
        assertTrue(run.gaps().distinct().size > 1)
    }

    @Test
    fun `jitter never pushes a coordinate off screen`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 1f, y = 0f, action = Action.Tap(10), delayAfterMs = 10),
                jitter = Jitter(positionPx = 50f, timeMs = 0L),
            ),
        ).run(maxDispatches = 100)

        run.dispatches.forEach {
            assertTrue(it.gesture.x >= 0f && it.gesture.y >= 0f, "negative coordinate: ${it.gesture}")
        }
    }

    @Test
    fun `zero jitter is exact`() {
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 42f, y = 43f, action = Action.Tap(10), delayAfterMs = 90),
                jitter = Jitter(positionPx = 0f, timeMs = 0L),
            ),
        ).run(maxDispatches = 5)

        assertTrue(run.dispatches.all { it.gesture.x == 42f && it.gesture.y == 43f })
        assertTrue(run.gaps().all { it == 100L })
    }
}

class ChunkDurationsTest {

    @Test
    fun `a press shorter than the cap is one chunk`() {
        assertEquals(listOf(5_000L), chunkDurations(totalMs = 5_000, maxMs = 60_000))
    }

    @Test
    fun `a press exactly at the cap is one chunk with no zero length tail`() {
        assertEquals(listOf(60_000L), chunkDurations(totalMs = 60_000, maxMs = 60_000))
    }

    @Test
    fun `one millisecond over the cap splits into two`() {
        assertEquals(listOf(60_000L, 1L), chunkDurations(totalMs = 60_001, maxMs = 60_000))
    }

    @Test
    fun `an exact multiple of the cap produces equal chunks only`() {
        assertEquals(listOf(60_000L, 60_000L), chunkDurations(totalMs = 120_000, maxMs = 60_000))
    }

    @Test
    fun `a long press splits into cap sized chunks plus a remainder`() {
        assertEquals(listOf(60_000L, 30_000L), chunkDurations(totalMs = 90_000, maxMs = 60_000))
    }

    @Test
    fun `the shortest possible press is one chunk`() {
        assertEquals(listOf(1L), chunkDurations(totalMs = 1, maxMs = 60_000))
    }

    @Test
    fun `chunks always sum to the requested total and never exceed the cap`() {
        val max = 60_000L
        listOf(1L, 999L, 59_999L, 60_000L, 60_001L, 90_000L, 120_000L, 3_600_000L).forEach { total ->
            val chunks = chunkDurations(total, max)
            assertEquals(total, chunks.sum(), "chunks for $total did not sum back")
            assertTrue(chunks.all { it in 1..max }, "bad chunk size for $total: $chunks")
        }
    }

    @Test
    fun `scheduler chunking agrees with chunkDurations`() {
        val total = 250_000L
        val max = 60_000L
        val run = FakeRun(
            profileOf(
                ClickPoint(x = 3f, y = 3f, action = Action.Hold(total), delayAfterMs = 0),
                repeat = Repeat.Count(1),
            ),
            maxGestureDurationMs = max,
        ).run(maxDispatches = 10)

        assertEquals(chunkDurations(total, max), run.dispatches.map { it.gesture.durationMs })
        assertEquals(StopReason.COMPLETED, run.stopReason)
    }
}
