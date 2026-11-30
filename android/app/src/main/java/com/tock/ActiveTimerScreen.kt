package com.tock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

@Composable
fun ActiveTimerScreen(
    timerState: TimerState,
    use24Hour: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onOpenEditor: () -> Unit,
    onTimerCompleted: () -> Unit,
    modifier: Modifier = Modifier,
    alarmState: AlarmState? = null
) {
    val context = LocalContext.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(context) {
        TockAudioPlayer.init(context)
    }

    LaunchedEffect(timerState.status, timerState.deadlineEpochMs) {
        nowMs = System.currentTimeMillis()
        var lastSecond = timerState.toHms(nowMs)
        while (timerState.status == TimerStatus.RUNNING) {
            val remaining = timerState.computeRemainingMs(nowMs)
            if (remaining <= 0L) {
                onTimerCompleted()
                break
            }
            delay(100L)
            nowMs = System.currentTimeMillis()
            val currentSecond = timerState.toHms(nowMs)
            if (currentSecond != lastSecond && timerState.computeRemainingMs(nowMs) > 0L) {
                lastSecond = currentSecond
                TockAudioPlayer.playTimerTick(context)
            }
        }
    }

    if (!timerState.isConfigured) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(TockColors.White)
                .systemBarsPadding()
                .testTag("empty_timer_screen"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "No Active Timer",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = TockColors.Gray
                )
                Button(
                    onClick = onOpenEditor,
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TockColors.SystemYellow,
                        contentColor = TockColors.DarkText
                    ),
                    modifier = Modifier.testTag("empty_set_timer_button")
                ) {
                    Text(
                        text = "Set Timer",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        return
    }

    val progress = timerState.computeProgress(nowMs)
    val (hours, minutes, seconds) = timerState.toHms(nowMs)
    val displayTimeState = if (hours > 0) {
        ClockTimeState(
            hourTens = hours / 10,
            hourOnes = hours % 10,
            minuteTens = minutes / 10,
            minuteOnes = minutes % 10,
            period = null
        )
    } else {
        ClockTimeState(
            hourTens = minutes / 10,
            hourOnes = minutes % 10,
            minuteTens = seconds / 10,
            minuteOnes = seconds % 10,
            period = null
        )
    }

    val showAlarmBell = alarmState != null && alarmState.enabled
    val alarmTimeText = remember(alarmState, use24Hour) {
        if (alarmState != null && alarmState.enabled) {
            val pattern = if (use24Hour) "HH:mm" else "h:mm a"
            SimpleDateFormat(pattern, Locale.getDefault()).format(Date(alarmState.nextTriggerEpochMs))
        } else {
            ""
        }
    }

    val fontFamily = rememberNoDramaFontFamily()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .testTag("active_timer_screen")
    ) {
        // Compute scale in dp against the 874 x 402 Figma frame
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val borderInset = (22f * scale).dp
        val strokeW = (12f * scale).dp
        val cornerR = (36f * scale).dp
        val topGapW = if (showAlarmBell) (196f * scale).dp else 0.dp
        val countdownSp = (154f * scale).sp
        val metaSp = (34f * scale).sp
        val buttonSize = (90f * scale).dp
        val bellSize = (30f * scale).dp

        val countdownStyle = remember(fontFamily, countdownSp) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = countdownSp,
                color = TockColors.DarkText,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(onOpenEditor) {
                    detectTapGestures(onDoubleTap = { onOpenEditor() })
                }
        ) {
            ProgressBorderBox(
                progress = progress,
                strokeWidth = strokeW,
                cornerRadius = cornerR,
                topGapWidth = topGapW,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(borderInset)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                        .padding(horizontal = (34f * scale).dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val isRunning = timerState.status == TimerStatus.RUNNING
                    Surface(
                        shape = CircleShape,
                        color = TockColors.Gray,
                        modifier = Modifier
                            .size(buttonSize)
                            .clip(CircleShape)
                            .clickable {
                                if (isRunning) onPause() else onResume()
                            }
                            .testTag("timer_pause_resume_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isRunning) {
                                PauseIcon(color = TockColors.LightSurface)
                            } else {
                                PlayIcon(color = TockColors.LightSurface)
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        RollingTimeDisplay(
                            timeState = displayTimeState,
                            style = countdownStyle,
                            animate = isRunning
                        )
                        if (timerState.status != TimerStatus.COMPLETED) {
                            Spacer(modifier = Modifier.height((4f * scale).dp))
                            Text(
                                text = if (timerState.status == TimerStatus.PAUSED) "Paused" else "Timer",
                                fontFamily = fontFamily,
                                fontSize = metaSp,
                                color = TockColors.Gray,
                                modifier = Modifier.testTag("timer_status_label")
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = TockColors.DarkRed,
                        modifier = Modifier
                            .size(buttonSize)
                            .clip(CircleShape)
                            .clickable(onClick = onCancel)
                            .testTag("timer_cancel_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CloseIcon(color = TockColors.SystemRed)
                        }
                    }
                }
            }

            // Bell + alarm time only shown when an alarm is set & enabled
            if (showAlarmBell) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = (8f * scale).dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((10f * scale).dp)
                ) {
                    BellIcon(color = TockColors.Gray, modifier = Modifier.size(bellSize))
                    Text(
                        text = alarmTimeText,
                        fontFamily = fontFamily,
                        fontSize = metaSp,
                        fontWeight = FontWeight.Normal,
                        color = TockColors.Gray,
                        modifier = Modifier.testTag("timer_finish_time")
                    )
                }
            }
        }
    }
}

@Composable
internal fun BellIcon(color: Color, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(id = R.drawable.ic_bell),
        contentDescription = null,
        colorFilter = ColorFilter.tint(color),
        modifier = modifier.size(20.dp)
    )
}

@Composable
internal fun PauseIcon(color: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val barW = size.width * 0.24f
        val barH = size.height * 0.76f
        val top = (size.height - barH) / 2f
        drawLine(
            color = color,
            start = Offset(size.width * 0.30f, top),
            end = Offset(size.width * 0.30f, top + barH),
            strokeWidth = barW,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width * 0.70f, top),
            end = Offset(size.width * 0.70f, top + barH),
            strokeWidth = barW,
            cap = StrokeCap.Round
        )
    }
}

@Composable
internal fun PlayIcon(color: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.25f, size.height * 0.15f)
            lineTo(size.width * 0.85f, size.height * 0.50f)
            lineTo(size.width * 0.25f, size.height * 0.85f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
internal fun CloseIcon(color: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val pad = size.width * 0.20f
        val stroke = 4.5.dp.toPx()
        drawLine(
            color = color,
            start = Offset(pad, pad),
            end = Offset(size.width - pad, size.height - pad),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width - pad, pad),
            end = Offset(pad, size.height - pad),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}
