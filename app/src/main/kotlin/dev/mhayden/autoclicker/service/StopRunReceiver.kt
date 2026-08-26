package dev.mhayden.autoclicker.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.mhayden.autoclicker.core.StopReason

/** Backs the Stop action on the run notification. */
class StopRunReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != ACTION_STOP) return
        ClickerAccessibilityService.instance?.stopRun(StopReason.STOPPED_BY_USER)
    }

    companion object {
        const val ACTION_STOP = "dev.mhayden.autoclicker.action.STOP_RUN"
    }
}
