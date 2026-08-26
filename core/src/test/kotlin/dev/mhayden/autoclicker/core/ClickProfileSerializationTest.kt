package dev.mhayden.autoclicker.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClickProfileSerializationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a full profile survives a round trip`() {
        val profile = ClickProfile(
            name = "Sequence",
            points = listOf(
                ClickPoint(x = 100.5f, y = 200.25f, action = Action.Tap(50), delayAfterMs = 120),
                ClickPoint(x = 640f, y = 1280f, action = Action.Hold(90_000), delayAfterMs = 0),
            ),
            startDelayMs = 3_000,
            repeat = Repeat.Count(5),
            jitter = Jitter(positionPx = 4f, timeMs = 25),
            autoStopAfterMs = 600_000,
        )

        assertEquals(profile, json.decodeFromString<ClickProfile>(json.encodeToString(profile)))
    }

    @Test
    fun `forever and null jitter survive a round trip`() {
        val profile = ClickProfile(
            name = "Simple",
            points = listOf(ClickPoint(x = 1f, y = 2f)),
            repeat = Repeat.Forever,
            jitter = null,
            autoStopAfterMs = null,
        )

        val restored = json.decodeFromString<ClickProfile>(json.encodeToString(profile))
        assertEquals(profile, restored)
        assertEquals(Repeat.Forever, restored.repeat)
        assertEquals(null, restored.jitter)
    }

    @Test
    fun `tap and hold stay distinguishable across a round trip`() {
        val profile = ClickProfile(
            points = listOf(
                ClickPoint(x = 1f, y = 1f, action = Action.Tap(50)),
                ClickPoint(x = 2f, y = 2f, action = Action.Hold(50)),
            ),
        )

        val restored = json.decodeFromString<ClickProfile>(json.encodeToString(profile))
        assertTrue(restored.points[0].action is Action.Tap)
        assertTrue(restored.points[1].action is Action.Hold)
    }

    @Test
    fun `defaults fill in for a minimal document`() {
        val restored = json.decodeFromString<ClickProfile>(
            """{"points":[{"x":10.0,"y":20.0}]}""",
        )

        assertEquals("Default", restored.name)
        assertEquals(DEFAULT_START_DELAY_MS, restored.startDelayMs)
        assertEquals(Repeat.Forever, restored.repeat)
        assertEquals(DEFAULT_AUTO_STOP_MS, restored.autoStopAfterMs)
        assertEquals(Action.Tap(DEFAULT_TAP_DURATION_MS), restored.points.single().action)
    }

    @Test
    fun `an empty profile is storable but not runnable`() {
        val empty = ClickProfile(points = emptyList())

        assertFalse(empty.isRunnable)
        assertEquals(empty, json.decodeFromString<ClickProfile>(json.encodeToString(empty)))
        assertFailsWith<IllegalArgumentException> { ClickScheduler(empty, 60_000L) }
    }

    @Test
    fun `invalid stored values are rejected rather than silently accepted`() {
        // A corrupt or hand-edited file must fail loudly so the repository can
        // fall back, instead of producing a profile that misbehaves at runtime.
        assertFailsWith<IllegalArgumentException> {
            json.decodeFromString<ClickProfile>(
                """{"points":[{"x":10.0,"y":20.0,"delayAfterMs":-5}]}""",
            )
        }
        assertFailsWith<IllegalArgumentException> {
            json.decodeFromString<ClickProfile>(
                """{"points":[],"repeat":{"type":"count","times":0}}""",
            )
        }
    }
}
