package dev.mhayden.autoclicker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.mhayden.autoclicker.core.ClickProfile
import dev.mhayden.autoclicker.core.StopReason
import dev.mhayden.autoclicker.data.ProfileRepository
import dev.mhayden.autoclicker.service.ClickerAccessibilityService
import dev.mhayden.autoclicker.service.ClickerRuntime
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val repository = remember { ProfileRepository(applicationContext) }
                    val scope = rememberCoroutineScope()

                    val profile by repository.profile.collectAsState(initial = ClickProfile())
                    val passOverlayTouches by repository.passOverlayTouches.collectAsState(initial = false)
                    val serviceConnected by ClickerRuntime.serviceConnected.collectAsState()
                    val runState by ClickerRuntime.runState.collectAsState()
                    val lastStopReason by ClickerRuntime.lastStopReason.collectAsState()

                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        AutoclickerScreen(
                            profile = profile,
                            passOverlayTouches = passOverlayTouches,
                            serviceConnected = serviceConnected,
                            runState = runState,
                            lastStopReason = lastStopReason,
                            onProfileChange = { updated -> scope.launch { repository.save(updated) } },
                            onPassOverlayTouchesChange = {
                                scope.launch { repository.setPassOverlayTouches(it) }
                            },
                            onOpenAccessibilitySettings = ::openAccessibilitySettings,
                            onOpenAppInfo = ::openAppInfo,
                            onDismissStopReason = ClickerRuntime::clearStopReason,
                            onPickPoint = {
                                ClickerAccessibilityService.instance?.pickPointAndAppend()
                                // Get out of the way so the user can see the target app.
                                moveTaskToBack(true)
                            },
                            onPreviewPoints = {
                                ClickerAccessibilityService.instance?.previewPoints(profile.points)
                                moveTaskToBack(true)
                            },
                            onStart = {
                                ClickerAccessibilityService.instance
                                    ?.startRun(profile, passOverlayTouches)
                                moveTaskToBack(true)
                            },
                            onStop = {
                                ClickerAccessibilityService.instance
                                    ?.stopRun(StopReason.STOPPED_BY_USER)
                            },
                        )
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        requestNotificationPermissionIfNeeded()
    }

    /**
     * The run notification is the failsafe stop control, so ask early rather
     * than at the moment a run starts.
     */
    private fun requestNotificationPermissionIfNeeded() {
        // The permission only exists from API 33; below that the notification
        // posts without one and requesting it would never resolve.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** App info is where "Allow restricted settings" lives for a sideloaded build. */
    private fun openAppInfo() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
