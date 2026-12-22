package dev.clocktock

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private val vm by viewModels<MainViewModel>()
    private var canRing by mutableStateOf(true)

    /** Set when ClockTock was opened as the assistant, so it should start listening once it can. */
    private var listenWhenReady by mutableStateOf(false)

    private val askToNotify = registerForActivityResult(RequestPermission()) { canRing = it }
    private val askForMic = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) vm.listen() else vm.micDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) listenWhenReady = intent.isAssist
        setContent {
            LaunchedEffect(listenWhenReady, vm.model) {
                when {
                    !listenWhenReady -> Unit
                    vm.model == ModelState.Ready -> {
                        listenWhenReady = false
                        if (!vm.listening) toggleMic()
                    }
                    vm.model is ModelState.Unavailable -> listenWhenReady = false // the reply says why
                }
            }
            MaterialTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) {
                AssistantScreen(vm, canRing, ::toggleMic, ::openNotificationSettings, ::openClock, ::openAccessibilitySettings)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.isAssist) listenWhenReady = true
    }

    private val Intent.isAssist get() = action == Intent.ACTION_ASSIST

    override fun onResume() {
        super.onResume()
        canRing = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        vm.prepareModel()
    }

    override fun onStart() {
        super.onStart()
        vm.open = ::startActivity
    }

    override fun onStop() {
        super.onStop()
        vm.open = null
        vm.stopListening()
    }

    private fun toggleMic() = when {
        vm.listening -> vm.stopListening()
        granted(Manifest.permission.RECORD_AUDIO) -> vm.listen()
        else -> askForMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun openNotificationSettings() = startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    private fun openAccessibilitySettings() = startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    private fun openClock() {
        try {
            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No clock app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
