package com.tock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class ClockOverlay {
    CLOCK,
    SETTING_TIMER,
    SETTING_ALARM,
    ACTIVE_TIMER,
    ACTIVE_ALARM,
    SCREEN_TIME,
    REMOTE_LAUNCHER,  // swipe-up from bottom → desktop app launcher
    MEDIA_PLAYER,     // swipe-right (left-to-right) → media player controls
    PC_STATS          // swipe-left (right-to-left) → laptop stats & AI agent approvals
}

/**
 * Fullscreen clock host that manages lifecycle-aware time updates,
 * burn-in protection, audio tick triggers, and double-tap Timer/Alarm access.
 */
@Composable
fun TockClockScreen(
    settings: ClockSettingsState,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    onNavigateHome: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentUse24Hour by rememberUpdatedState(settings.use24Hour)
    val currentBurnIn by rememberUpdatedState(settings.burnInProtection)

    DisposableEffect(context) {
        TimerAlarmRepository.ensureLoaded(context)
        onDispose { }
    }

    val timerState by TimerAlarmRepository.timerState.collectAsStateWithLifecycle()
    val alarmState by TimerAlarmRepository.alarmState.collectAsStateWithLifecycle()
    val systemNextAlarmEpochMs by TimerAlarmRepository.systemNextAlarmEpochMs.collectAsStateWithLifecycle()

    var overlay by remember { mutableStateOf(ClockOverlay.CLOCK) }

    var timeState by remember {
        mutableStateOf(currentClockTimeState(use24Hour = settings.use24Hour))
    }
    var animateDigits by remember { mutableStateOf(false) }
    var burnInOffset by remember {
        mutableStateOf(computeBurnInOffset(settings.burnInProtection))
    }

    // Recompute immediately without rolling animation when 24h or burn-in preference changes
    DisposableEffect(settings.use24Hour, settings.burnInProtection) {
        animateDigits = false
        timeState = currentClockTimeState(use24Hour = settings.use24Hour)
        burnInOffset = computeBurnInOffset(settings.burnInProtection)
        onDispose { }
    }

    // Lifecycle-aware system time, date, and timezone listener
    DisposableEffect(context, lifecycleOwner) {
        val syncTimeAndSound = { isLiveTick: Boolean ->
            val cal = Calendar.getInstance()
            val next = currentClockTimeState(use24Hour = currentUse24Hour, calendar = cal)
            if (isLiveTick && next != timeState) {
                val hourChanged = next.hourTens != timeState.hourTens || next.hourOnes != timeState.hourOnes
                if (hourChanged) {
                    TockAudioPlayer.playHourTick(context)
                } else {
                    TockAudioPlayer.playMinuteTick(context)
                }
            }
            animateDigits = isLiveTick
            timeState = next
            burnInOffset = computeBurnInOffset(currentBurnIn)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val isMinuteTick = intent.action == Intent.ACTION_TIME_TICK
                syncTimeAndSound(isMinuteTick)
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, filter)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                TimerAlarmRepository.syncWithClock(context)
                syncTimeAndSound(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    if (overlay != ClockOverlay.CLOCK) {
        BackHandler {
            overlay = when (overlay) {
                ClockOverlay.SETTING_TIMER -> {
                    if (timerState.isConfigured) ClockOverlay.ACTIVE_TIMER else ClockOverlay.CLOCK
                }
                ClockOverlay.SETTING_ALARM -> {
                    if (alarmState != null) ClockOverlay.ACTIVE_ALARM else ClockOverlay.CLOCK
                }
                ClockOverlay.ACTIVE_TIMER,
                ClockOverlay.ACTIVE_ALARM,
                ClockOverlay.SCREEN_TIME,
                ClockOverlay.REMOTE_LAUNCHER -> ClockOverlay.CLOCK
                ClockOverlay.MEDIA_PLAYER,
                ClockOverlay.PC_STATS -> ClockOverlay.CLOCK
                ClockOverlay.CLOCK -> ClockOverlay.CLOCK
            }
        }
    }

    val density = LocalDensity.current
    val burnInPxX = with(density) { burnInOffset.first.dp.toPx() }
    val burnInPxY = with(density) { burnInOffset.second.dp.toPx() }

    AnimatedContent(
        targetState = overlay,
        transitionSpec = {
            when {
                initialState == ClockOverlay.CLOCK && targetState == ClockOverlay.SCREEN_TIME ->
                    TockMotion.verticalSheetTransition(fromBottom = false)
                initialState == ClockOverlay.SCREEN_TIME && targetState == ClockOverlay.CLOCK ->
                    TockMotion.verticalSheetTransition(fromBottom = true)

                initialState == ClockOverlay.CLOCK && targetState == ClockOverlay.REMOTE_LAUNCHER ->
                    TockMotion.verticalSheetTransition(fromBottom = true)
                initialState == ClockOverlay.REMOTE_LAUNCHER && targetState == ClockOverlay.CLOCK ->
                    TockMotion.verticalSheetTransition(fromBottom = false)

                initialState == ClockOverlay.CLOCK && targetState == ClockOverlay.MEDIA_PLAYER ->
                    TockMotion.horizontalPushTransition(forward = false)
                initialState == ClockOverlay.MEDIA_PLAYER && targetState == ClockOverlay.CLOCK ->
                    TockMotion.horizontalPushTransition(forward = true)

                initialState == ClockOverlay.CLOCK && targetState == ClockOverlay.PC_STATS ->
                    TockMotion.horizontalPushTransition(forward = true)
                initialState == ClockOverlay.PC_STATS && targetState == ClockOverlay.CLOCK ->
                    TockMotion.horizontalPushTransition(forward = false)

                initialState == ClockOverlay.CLOCK &&
                    (targetState == ClockOverlay.SETTING_TIMER || targetState == ClockOverlay.SETTING_ALARM) ->
                    TockMotion.modalPresentationTransition(entering = true)
                (initialState == ClockOverlay.SETTING_TIMER || initialState == ClockOverlay.SETTING_ALARM) &&
                    targetState == ClockOverlay.CLOCK ->
                    TockMotion.modalPresentationTransition(entering = false)

                (initialState == ClockOverlay.SETTING_TIMER || initialState == ClockOverlay.SETTING_ALARM) &&
                    (targetState == ClockOverlay.ACTIVE_TIMER || targetState == ClockOverlay.ACTIVE_ALARM) ->
                    TockMotion.horizontalPushTransition(forward = true)
                (initialState == ClockOverlay.ACTIVE_TIMER || initialState == ClockOverlay.ACTIVE_ALARM) &&
                    (targetState == ClockOverlay.SETTING_TIMER || targetState == ClockOverlay.SETTING_ALARM) ->
                    TockMotion.horizontalPushTransition(forward = false)

                else -> TockMotion.gentleScaleFadeTransition()
            }
        },
        label = "clockOverlayTransition",
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
    ) { currentOverlay ->
        when (currentOverlay) {
            ClockOverlay.CLOCK -> {
                var dragX by remember { mutableFloatStateOf(0f) }
                var dragY by remember { mutableFloatStateOf(0f) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(onNavigateHome) {
                            val tapWindowMs = viewConfiguration.doubleTapTimeoutMillis
                            coroutineScope {
                                var tapCount = 0
                                var pendingJob: kotlinx.coroutines.Job? = null
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    val up = waitForUpOrCancellation()
                                    if (up != null) {
                                        tapCount++
                                        pendingJob?.cancel()
                                        if (tapCount >= 3) {
                                            tapCount = 0
                                            onNavigateHome?.invoke()
                                        } else {
                                            pendingJob = launch {
                                                delay(tapWindowMs)
                                                if (tapCount == 2) {
                                                    overlay = ClockOverlay.SETTING_TIMER
                                                }
                                                tapCount = 0
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    dragX = 0f
                                    dragY = 0f
                                },
                                onDrag = { _, dragAmount ->
                                    dragX += dragAmount.x
                                    dragY += dragAmount.y
                                    if (kotlin.math.abs(dragY) >= kotlin.math.abs(dragX)) {
                                        if (dragY > 96f) {
                                            dragX = 0f
                                            dragY = 0f
                                            overlay = ClockOverlay.SCREEN_TIME
                                        } else if (dragY < -96f) {
                                            dragX = 0f
                                            dragY = 0f
                                            overlay = ClockOverlay.REMOTE_LAUNCHER
                                        }
                                    } else {
                                        if (dragX > 96f) {
                                            dragX = 0f
                                            dragY = 0f
                                            overlay = ClockOverlay.MEDIA_PLAYER
                                        } else if (dragX < -96f) {
                                            dragX = 0f
                                            dragY = 0f
                                            overlay = ClockOverlay.PC_STATS
                                        }
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    NoDramaClockFace(
                        timeState = timeState,
                        animateDigits = animateDigits,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = burnInPxX
                                translationY = burnInPxY
                            }
                    )
                }
            }

            ClockOverlay.SETTING_TIMER, ClockOverlay.SETTING_ALARM -> {
                val nowMs = remember(currentOverlay, timerState) { System.currentTimeMillis() }
                val initialTimerHms = remember(timerState, nowMs) {
                    if (timerState.isConfigured && timerState.computeRemainingMs(nowMs) > 0L) {
                        timerState.toHms(nowMs)
                    } else {
                        Triple(0, 10, 30)
                    }
                }
                val initialAlarmHms = remember(alarmState) {
                    if (alarmState != null) {
                        Triple(alarmState!!.hour24, alarmState!!.minute, alarmState!!.second)
                    } else {
                        Triple(7, 0, 0)
                    }
                }

                TimerAlarmSettingScreen(
                    initialMode = if (currentOverlay == ClockOverlay.SETTING_ALARM) {
                        SettingMode.ALARM
                    } else {
                        SettingMode.TIMER
                    },
                    initialTimerHms = initialTimerHms,
                    initialAlarmHms = initialAlarmHms,
                    initialRepeatDays = alarmState?.repeatDays ?: emptySet(),
                    onConfirmTimer = { h, m, s ->
                        TimerAlarmRepository.setTimer(context, h, m, s)
                        overlay = ClockOverlay.ACTIVE_TIMER
                    },
                    onConfirmAlarm = { h, m, s, repeatDays ->
                        TimerAlarmRepository.setAlarm(context, h, m, s, repeatDays)
                        overlay = ClockOverlay.ACTIVE_ALARM
                    },
                    onBack = { overlay = ClockOverlay.CLOCK }
                )
            }

            ClockOverlay.ACTIVE_TIMER -> {
                ActiveTimerScreen(
                    timerState = timerState,
                    use24Hour = settings.use24Hour,
                    alarmState = alarmState,
                    systemNextAlarmEpochMs = systemNextAlarmEpochMs,
                    onPause = { TimerAlarmRepository.pauseTimer(context) },
                    onResume = { TimerAlarmRepository.resumeTimer(context) },
                    onCancel = {
                        TimerAlarmRepository.cancelTimer(context)
                        overlay = ClockOverlay.CLOCK
                    },
                    onOpenEditor = { overlay = ClockOverlay.SETTING_TIMER },
                    onTimerCompleted = {
                        TimerAlarmRepository.markTimerCompleted(context)
                        TockAudioPlayer.playHourTick(context)
                    }
                )
            }

            ClockOverlay.ACTIVE_ALARM -> {
                ActiveAlarmScreen(
                    alarmState = alarmState,
                    use24Hour = settings.use24Hour,
                    systemNextAlarmEpochMs = systemNextAlarmEpochMs,
                    onToggleEnabled = { enabled ->
                        TimerAlarmRepository.toggleAlarmEnabled(context, enabled)
                    },
                    onDeleteAlarm = {
                        TimerAlarmRepository.deleteAlarm(context)
                        overlay = ClockOverlay.CLOCK
                    },
                    onOpenEditor = { overlay = ClockOverlay.SETTING_ALARM }
                )
            }

            ClockOverlay.SCREEN_TIME -> {
                ScreenTimeScreen(
                    onSwipeUpToClose = { overlay = ClockOverlay.CLOCK }
                )
            }

            ClockOverlay.REMOTE_LAUNCHER -> {
                RemoteAppLauncherScreen(
                    onDismiss = { overlay = ClockOverlay.CLOCK }
                )
            }

            ClockOverlay.MEDIA_PLAYER -> {
                MediaPlayerScreen(
                    onDismiss = { overlay = ClockOverlay.CLOCK }
                )
            }

            ClockOverlay.PC_STATS -> {
                PcStatsScreen(
                    onDismiss = { overlay = ClockOverlay.CLOCK }
                )
            }
        }
    }
}

@Composable
private fun BackToClockPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = TockColors.LightSurface,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("back_to_clock_pill")
    ) {
        Text(
            text = "Clock",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = TockColors.DarkText,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

private fun computeBurnInOffset(enabled: Boolean): Pair<Float, Float> {
    if (!enabled) return 0f to 0f
    val stepDp = 14f
    val minuteEpoch = (System.currentTimeMillis() / 60_000L).toInt()
    val phase = minuteEpoch % 12
    val angleRad = phase * (2.0 * PI / 12.0)
    return (cos(angleRad) * stepDp).toFloat() to (sin(angleRad) * stepDp).toFloat()
}
