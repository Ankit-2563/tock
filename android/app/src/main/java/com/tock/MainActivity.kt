package com.tock

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : AppCompatActivity() {

    private var uiState by mutableStateOf(HomeUiState())

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TockAudioPlayer.init(this)
        ensureNotificationPermission()
        refreshUiState()

        setContent {
            val timerState by TimerAlarmRepository.timerState.collectAsStateWithLifecycle()
            val alarmState by TimerAlarmRepository.alarmState.collectAsStateWithLifecycle()

            HomeScreen(
                uiState = uiState,
                hasActiveTimer = timerState.status == TimerStatus.RUNNING || timerState.status == TimerStatus.PAUSED,
                hasActiveAlarm = alarmState.enabled,
                onThemeSelected = { theme ->
                    TockPreferences.setTheme(this, theme.id)
                    uiState = uiState.copy(selectedTheme = theme)
                },
                onLaunchClock = {
                    val intent = Intent(this, ClockActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(intent)
                },
                on24HourToggle = { enabled ->
                    TockPreferences.set24Hour(this, enabled)
                    uiState = uiState.copy(use24Hour = enabled)
                },
                onDndToggle = { enabled ->
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    } else {
                        TockPreferences.setDndEnabled(this, enabled)
                        uiState = uiState.copy(
                            dndEnabled = enabled,
                            hasDndPermission = nm.isNotificationPolicyAccessGranted
                        )
                    }
                },
                onBurnInToggle = { enabled ->
                    TockPreferences.setBurnInProtection(this, enabled)
                    uiState = uiState.copy(burnInProtection = enabled)
                },
                onSoundToggle = { enabled ->
                    TockPreferences.setSoundEnabled(this, enabled)
                    uiState = uiState.copy(soundEnabled = enabled)
                },
                onLowPowerToggle = { enabled ->
                    TockPreferences.setLowPower(this, enabled)
                    uiState = uiState.copy(lowPower = enabled)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUiState()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun refreshUiState() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        uiState = HomeUiState(
            selectedTheme = ClockTheme.NO_DRAMA,
            use24Hour = TockPreferences.is24Hour(this),
            dndEnabled = TockPreferences.isDndEnabled(this),
            hasDndPermission = nm.isNotificationPolicyAccessGranted,
            burnInProtection = TockPreferences.isBurnInProtection(this),
            soundEnabled = TockPreferences.isSoundEnabled(this),
            lowPower = TockPreferences.isLowPower(this)
        )
    }
}
