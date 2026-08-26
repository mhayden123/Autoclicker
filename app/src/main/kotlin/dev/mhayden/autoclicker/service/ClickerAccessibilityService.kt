package dev.mhayden.autoclicker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import dev.mhayden.autoclicker.core.ClickPoint
import dev.mhayden.autoclicker.core.ClickProfile
import dev.mhayden.autoclicker.core.ClickScheduler
import dev.mhayden.autoclicker.core.Command
import dev.mhayden.autoclicker.core.GestureSpec
import dev.mhayden.autoclicker.core.StopReason
import dev.mhayden.autoclicker.data.ProfileRepository
import dev.mhayden.autoclicker.overlay.OverlayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The only part of the app that can actually touch another app's UI.
 *
 * The run loop is chained from the gesture result callback, never from an
 * independent timer: `dispatchGesture` is asynchronous and dispatching while
 * one is in flight cancels the in-flight gesture. Timing comes from
 * [ClickScheduler], which is handed `SystemClock.elapsedRealtime()` and hands
 * back an absolute time to fire at.
 */
class ClickerAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val gestureFactory = GestureFactory()
    private lateinit var overlay: OverlayController
    private lateinit var notifications: RunNotifications

    private var scheduler: ClickScheduler? = null
    private var previousStroke: StrokeDescription? = null
    private var pendingDispatch: Runnable? = null
    private var activeProfile: ClickProfile? = null
    private var passOverlayTouches = false
    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED
    private var countdownEndsAtMs = 0L

    private val repository by lazy { ProfileRepository(this) }
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    /** Stops the run when the screen goes off; a run must never outlive the user watching it. */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopRun(StopReason.STOPPED_BY_USER)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = OverlayController(this)
        notifications = RunNotifications(this)
        lastOrientation = resources.configuration.orientation

        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        instance = this
        ClickerRuntime.setServiceConnected(true)
        overlay.showBubble(onTap = ::toggleRunFromBubble)
    }

    /** We never consume events; the minimal event type in the config exists only to satisfy the platform. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        stopRun(StopReason.STOPPED_BY_USER)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == lastOrientation) return
        lastOrientation = newConfig.orientation
        // Coordinates are absolute screen pixels, so they are meaningless after
        // a rotation. Stopping beats tapping somewhere unintended.
        if (isRunning) {
            Log.i(TAG, "stopping run: screen rotated, coordinates are stale")
            stopRun(StopReason.STOPPED_BY_USER)
        }
        overlay.setMarkers(emptyList())
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        stopRun(StopReason.STOPPED_BY_USER)
        runCatching { unregisterReceiver(screenOffReceiver) }
        serviceScope.cancel()
        if (::overlay.isInitialized) overlay.removeAll()
        if (::notifications.isInitialized) notifications.clear()
        if (instance === this) instance = null
        ClickerRuntime.setServiceConnected(false)
    }

    // ---------------------------------------------------------------- picking

    /**
     * Puts the screen into touch-to-set-coordinate mode and appends whatever
     * the user taps to the stored profile.
     *
     * The service writes the result rather than handing it back to the UI,
     * because the Activity is in the background during picking and may not
     * survive to receive a callback.
     */
    fun pickPointAndAppend() {
        if (isRunning) return
        overlay.showPointPicker(PICKER_PROMPT) { x, y ->
            serviceScope.launch {
                val current = repository.profile.first()
                val updated = current.copy(points = current.points + ClickPoint(x = x, y = y))
                repository.save(updated)
                overlay.setMarkers(updated.points)
            }
        }
    }

    fun cancelPicking() = overlay.hidePointPicker()

    /** Shows the stored points on screen without starting a run. */
    fun previewPoints(points: List<ClickPoint>) {
        if (isRunning) return
        overlay.setMarkers(points)
    }

    // ------------------------------------------------------------------- run

    val isRunning: Boolean get() = scheduler?.isRunning == true

    fun startRun(profile: ClickProfile, passOverlayTouches: Boolean = false) {
        if (isRunning) return
        if (!profile.isRunnable) {
            Log.w(TAG, "refusing to start: profile has no points")
            return
        }

        this.activeProfile = profile
        this.passOverlayTouches = passOverlayTouches
        previousStroke = null

        overlay.setMarkers(profile.points, activeIndex = 0)
        // Injected taps go to whatever window is under the coordinate, so get
        // the bubble off any target before the first gesture goes out.
        if (overlay.moveBubbleClearOf(profile.points)) {
            Log.i(TAG, "moved the control bubble clear of a target point")
        }

        val runScheduler = ClickScheduler(
            profile = profile,
            maxGestureDurationMs = gestureFactory.maxGestureDurationMs(),
        )
        scheduler = runScheduler

        notifications.showRunning()
        ClickerRuntime.setRunState(RunState.Running(passesCompleted = 0))

        // start() is what marks the scheduler running, and the countdown checks
        // that, so ask for the first command before starting the countdown.
        val firstCommand = runScheduler.start(SystemClock.elapsedRealtime())
        startCountdown(profile.startDelayMs)
        execute(firstCommand)
    }

    fun stopRun(reason: StopReason) {
        val wasRunning = scheduler?.isRunning == true
        scheduler?.stop()
        scheduler = null
        previousStroke = null
        activeProfile = null

        pendingDispatch?.let { handler.removeCallbacks(it) }
        pendingDispatch = null
        handler.removeCallbacksAndMessages(null)

        if (::overlay.isInitialized) {
            overlay.setMarkers(emptyList())
            overlay.setBubbleTouchable(true)
            overlay.updateBubble(isRunning = false, countdownSeconds = null)
        }
        if (::notifications.isInitialized) notifications.clear()

        if (wasRunning) {
            Log.i(TAG, "run stopped: $reason")
            ClickerRuntime.setStopped(reason)
        } else {
            ClickerRuntime.setRunState(RunState.Idle)
        }
    }

    private fun toggleRunFromBubble() {
        if (isRunning) {
            stopRun(StopReason.STOPPED_BY_USER)
        } else {
            activeProfile?.let { startRun(it, passOverlayTouches) }
        }
    }

    /** Ticks the bubble down so there is a visible window to bail out in. */
    private fun startCountdown(startDelayMs: Long) {
        countdownEndsAtMs = SystemClock.elapsedRealtime() + startDelayMs
        if (startDelayMs <= 0L) {
            finishCountdown()
            return
        }
        val tick = object : Runnable {
            override fun run() {
                if (!isRunning) return
                val remaining = countdownEndsAtMs - SystemClock.elapsedRealtime()
                if (remaining <= 0L) {
                    finishCountdown()
                    return
                }
                val secondsLeft = ((remaining + 999L) / 1000L).toInt()
                overlay.updateBubble(isRunning = true, countdownSeconds = secondsLeft)
                ClickerRuntime.setRunState(RunState.Starting(secondsLeft))
                handler.postDelayed(this, COUNTDOWN_TICK_MS)
            }
        }
        handler.post(tick)
    }

    private fun finishCountdown() {
        if (!isRunning) return
        overlay.updateBubble(isRunning = true, countdownSeconds = null)
        ClickerRuntime.setRunState(RunState.Running(scheduler?.passesCompleted ?: 0))
    }

    private val isCountingDown: Boolean
        get() = SystemClock.elapsedRealtime() < countdownEndsAtMs

    // -------------------------------------------------------------- dispatch

    private fun execute(command: Command) {
        when (command) {
            is Command.Finish -> stopRun(command.reason)

            is Command.Dispatch -> {
                val delayMs = (command.atElapsedMs - SystemClock.elapsedRealtime())
                    .coerceAtLeast(0L)
                val runnable = Runnable { dispatch(command.gesture) }
                pendingDispatch = runnable
                handler.postDelayed(runnable, delayMs)
            }
        }
    }

    private fun dispatch(spec: GestureSpec) {
        pendingDispatch = null
        val current = scheduler ?: return
        if (!current.isRunning) return

        val built = try {
            gestureFactory.build(spec, previousStroke)
        } catch (failure: IllegalArgumentException) {
            // A path or duration the platform will not accept. Never silently retry.
            Log.e(TAG, "could not build gesture for $spec", failure)
            stopRun(StopReason.GESTURE_FAILED)
            return
        }
        previousStroke = built.stroke

        overlay.setActiveMarker(current.currentPointIndex)
        if (passOverlayTouches) overlay.setBubbleTouchable(false)

        val accepted = dispatchGesture(built.description, resultCallback, handler)
        if (!accepted) {
            // The platform refused outright - typically the service lost gesture
            // capability. Fail loudly rather than looping on a dead dispatcher.
            Log.e(TAG, "dispatchGesture refused the gesture")
            stopRun(StopReason.GESTURE_FAILED)
        }
    }

    private val resultCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            if (passOverlayTouches) overlay.setBubbleTouchable(true)
            val current = scheduler ?: return
            if (!isCountingDown) {
                ClickerRuntime.setRunState(RunState.Running(current.passesCompleted))
            }
            execute(current.onGestureCompleted(SystemClock.elapsedRealtime()))
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            if (passOverlayTouches) overlay.setBubbleTouchable(true)
            val current = scheduler ?: return
            // Mid-hold this means the press was dropped. The scheduler turns
            // this into a hard stop rather than a retry.
            Log.w(TAG, "gesture cancelled by the platform")
            execute(current.onGestureCancelled(SystemClock.elapsedRealtime()))
        }
    }

    companion object {
        private const val TAG = "Autoclicker"
        private const val COUNTDOWN_TICK_MS = 200L
        private const val PICKER_PROMPT = "Tap the spot you want to click"

        @Volatile
        var instance: ClickerAccessibilityService? = null
            private set

        /** True when the user has actually enabled the service in Settings. */
        val isServiceEnabled: Boolean get() = instance != null
    }
}
