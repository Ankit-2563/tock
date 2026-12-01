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
        TockMediaRepository.ensureRegistered(this)
        TimerAlarmRepository.ensureLoaded(this)
        ensureNotificationPermission()
        refreshUiState()

        setContent {
            val timerState by TimerAlarmRepository.timerState.collectAsStateWithLifecycle()
            val alarmState by TimerAlarmRepository.alarmState.collectAsStateWithLifecycle()

            HomeScreen(
                uiState = uiState,
                timerState = timerState,
                alarmState = alarmState,
                onSelectThemeAndLaunch = { theme ->
                    TockPreferences.setTheme(this, theme.id)
                    uiState = uiState.copy(selectedTheme = theme)
                    val intent = Intent(this, ClockActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(intent)
                },
                onSetTimer = { h, m, s -> TimerAlarmRepository.setTimer(this, h, m, s) },
                onPauseTimer = { TimerAlarmRepository.pauseTimer(this) },
                onResumeTimer = { TimerAlarmRepository.resumeTimer(this) },
                onCancelTimer = { TimerAlarmRepository.cancelTimer(this) },
                onTimerCompleted = {
                    TimerAlarmRepository.markTimerCompleted(this)
                    TockAudioPlayer.playHourTick(this)
                },
                onSetAlarm = { h, m, s, repeatDays ->
                    TimerAlarmRepository.setAlarm(this, h, m, s, repeatDays)
                },
                onToggleAlarmEnabled = { enabled ->
                    TimerAlarmRepository.toggleAlarmEnabled(this, enabled)
                },
                onDeleteAlarm = { TimerAlarmRepository.deleteAlarm(this) },
                onToggle24Hour = { enabled ->
                    TockPreferences.set24Hour(this, enabled)
                    uiState = uiState.copy(use24Hour = enabled)
                },
                onToggleDnd = { enabled ->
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
                onToggleBurnIn = { enabled ->
                    TockPreferences.setBurnInProtection(this, enabled)
                    uiState = uiState.copy(burnInProtection = enabled)
                },
                onToggleSound = { enabled ->
                    TockPreferences.setSoundEnabled(this, enabled)
                    uiState = uiState.copy(soundEnabled = enabled)
                },
                onToggleLowPower = { enabled ->
                    TockPreferences.setLowPower(this, enabled)
                    uiState = uiState.copy(lowPower = enabled)
                },
                onOpenScreenSaverSettings = {
                    try {
                        startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        TimerAlarmRepository.syncWithClock(this)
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
