package com.tock

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.min

@Composable
fun ActiveAlarmScreen(
    alarmState: AlarmState?,
    use24Hour: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onDeleteAlarm: () -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier,
    systemNextAlarmEpochMs: Long? = null
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val effectiveAlarm = remember(alarmState, systemNextAlarmEpochMs) {
        if (alarmState != null) {
            alarmState
        } else if (systemNextAlarmEpochMs != null && systemNextAlarmEpochMs > System.currentTimeMillis()) {
            val cal = Calendar.getInstance().apply { timeInMillis = systemNextAlarmEpochMs }
            AlarmState(
                hour24 = cal.get(Calendar.HOUR_OF_DAY),
                minute = cal.get(Calendar.MINUTE),
                second = cal.get(Calendar.SECOND),
                enabled = true,
                repeatDays = emptySet(),
                setAtEpochMs = System.currentTimeMillis() - 3_600_000L,
                nextTriggerEpochMs = systemNextAlarmEpochMs
            )
        } else {
            null
        }
    }
    val isSystemAlarm = alarmState == null && effectiveAlarm != null

    LaunchedEffect(effectiveAlarm?.enabled, effectiveAlarm?.nextTriggerEpochMs) {
        nowMs = System.currentTimeMillis()
        while (effectiveAlarm != null && effectiveAlarm.enabled) {
            delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }

    if (effectiveAlarm == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(TockColors.White)
                .systemBarsPadding()
                .testTag("empty_alarm_screen"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "No Alarm Set",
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
                    modifier = Modifier.testTag("empty_set_alarm_button")
                ) {
                    Text(
                        text = "Set Alarm",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        return
    }

    val progress = effectiveAlarm.computeProgress(nowMs)
    val timeState = formatClockTime(
        rawHour24 = effectiveAlarm.hour24,
        minute = effectiveAlarm.minute,
        use24Hour = use24Hour
    )
    val nextTriggerText = remember(effectiveAlarm.nextTriggerEpochMs, effectiveAlarm.enabled, use24Hour) {
        if (!effectiveAlarm.enabled) {
            "Off"
        } else {
            val pattern = if (use24Hour) "EEE HH:mm" else "EEE h:mm a"
            SimpleDateFormat(pattern, Locale.getDefault()).format(Date(effectiveAlarm.nextTriggerEpochMs))
        }
    }

    val showAlarmBell = effectiveAlarm.enabled
    val fontFamily = rememberNoDramaFontFamily()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .testTag("active_alarm_screen")
    ) {
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val borderInset = (28f * scale).dp   // pushed 4-5% farther from screen edge
        val strokeW = (12f * scale).dp
        val cornerR = (36f * scale).dp
        // Top gap: ~396px in Figma frame (only when bell is shown)
        val topGapW = if (showAlarmBell) (396f * scale).dp else 0.dp
        val alarmSp = (154f * scale).sp
        val metaSp = (34f * scale).sp
        val buttonSize = (90f * scale).dp
        val bellSize = (30f * scale).dp

        val alarmStyle = remember(fontFamily, alarmSp, effectiveAlarm.enabled) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = alarmSp,
                color = if (effectiveAlarm.enabled) TockColors.DarkText else TockColors.Gray,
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
                        .padding(horizontal = (48f * scale).dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val toggleInteraction = remember { MutableInteractionSource() }
                    val toggleScale = rememberTockPressScale(toggleInteraction, pressedScale = 0.93f)
                    val toggleBg by animateColorAsState(
                        targetValue = if (effectiveAlarm.enabled) TockColors.SystemGreen else TockColors.Gray,
                        animationSpec = tween(TockMotion.CONTROL_COLOR_MS, easing = TockMotion.AppleEase),
                        label = "alarmToggleColor"
                    )
                    Surface(
                        shape = CircleShape,
                        color = toggleBg,
                        modifier = Modifier
                            .size(buttonSize)
                            .graphicsLayer {
                                scaleX = toggleScale.value
                                scaleY = toggleScale.value
                            }
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = toggleInteraction,
                                indication = null
                            ) {
                                if (isSystemAlarm) onOpenEditor() else onToggleEnabled(!effectiveAlarm.enabled)
                            }
                            .testTag("alarm_toggle_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            PowerToggleIcon(color = TockColors.LightSurface)
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy((8f * scale).dp)
                        ) {
                            RollingTimeDisplay(
                                timeState = timeState,
                                style = alarmStyle,
                                animate = false
                            )
                            if (timeState.period != null) {
                                Text(
                                    text = timeState.period,
                                    fontFamily = fontFamily,
                                    fontSize = (28f * scale).sp,
                                    color = if (effectiveAlarm.enabled) TockColors.DarkText else TockColors.Gray,
                                    modifier = Modifier.padding(bottom = (18f * scale).dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height((4f * scale).dp))
                        Text(
                            text = when {
                                isSystemAlarm -> "System Alarm"
                                effectiveAlarm.enabled -> "Alarm"
                                else -> "Disabled"
                            },
                            fontFamily = fontFamily,
                            fontSize = metaSp,
                            color = TockColors.Gray,
                            modifier = Modifier.testTag("alarm_status_label")
                        )
                    }

                    val deleteInteraction = remember { MutableInteractionSource() }
                    val deleteScale = rememberTockPressScale(deleteInteraction, pressedScale = 0.93f)
                    Surface(
                        shape = CircleShape,
                        color = TockColors.DarkRed,
                        modifier = Modifier
                            .size(buttonSize)
                            .graphicsLayer {
                                scaleX = deleteScale.value
                                scaleY = deleteScale.value
                            }
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = deleteInteraction,
                                indication = null,
                                onClick = onDeleteAlarm
                            )
                            .testTag("alarm_delete_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CloseIcon(color = TockColors.SystemRed)
                        }
                    }
                }
            }

            // Bell + next occurrence only shown when alarm is enabled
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
                        text = nextTriggerText,
                        fontFamily = fontFamily,
                        fontSize = metaSp,
                        fontWeight = FontWeight.Normal,
                        color = TockColors.Gray,
                        modifier = Modifier.testTag("alarm_next_trigger")
                    )
                }
            }
        }
    }
}

@Composable
private fun PowerToggleIcon(color: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val r = size.minDimension * 0.36f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            color = color,
            radius = r,
            center = center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
