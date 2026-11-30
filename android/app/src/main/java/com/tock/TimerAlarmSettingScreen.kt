package com.tock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.snapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.min

enum class SettingMode(val label: String, val actionLabel: String) {
    TIMER("Timer", "Set Timer"),
    ALARM("Alarm", "Set Alarm")
}

private data class HmsDraft(
    val hours: Int,
    val minutes: Int,
    val seconds: Int
)

private val WEEK_DAYS = listOf(
    Calendar.SUNDAY to "S",
    Calendar.MONDAY to "M",
    Calendar.TUESDAY to "T",
    Calendar.WEDNESDAY to "W",
    Calendar.THURSDAY to "T",
    Calendar.FRIDAY to "F",
    Calendar.SATURDAY to "S"
)

@Composable
fun TimerAlarmSettingScreen(
    initialMode: SettingMode,
    initialTimerHms: Triple<Int, Int, Int>,
    initialAlarmHms: Triple<Int, Int, Int>,
    initialRepeatDays: Set<Int>,
    onConfirmTimer: (hours: Int, minutes: Int, seconds: Int) -> Unit,
    onConfirmAlarm: (hour24: Int, minute: Int, second: Int, repeatDays: Set<Int>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var mode by remember(initialMode) { mutableStateOf(initialMode) }

    var timerDraft by remember(initialTimerHms) {
        mutableStateOf(
            HmsDraft(
                hours = initialTimerHms.first.coerceIn(0, 99),
                minutes = initialTimerHms.second.coerceIn(0, 59),
                seconds = initialTimerHms.third.coerceIn(0, 59)
            )
        )
    }

    var alarmDraft by remember(initialAlarmHms) {
        mutableStateOf(
            HmsDraft(
                hours = initialAlarmHms.first.coerceIn(0, 23),
                minutes = initialAlarmHms.second.coerceIn(0, 59),
                seconds = initialAlarmHms.third.coerceIn(0, 59)
            )
        )
    }
    var repeatDays by remember(initialRepeatDays) { mutableStateOf(initialRepeatDays) }

    val fontFamily = rememberNoDramaFontFamily()
    val textMeasurer = rememberTextMeasurer()
    val context = LocalContext.current

    LaunchedEffect(context) {
        TockAudioPlayer.init(context)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .pointerInput(onBack) {
                detectTapGestures(onDoubleTap = { onBack() })
            }
            .testTag("timer_alarm_setting_screen")
    ) {
        val density = LocalDensity.current
        // Compute scale in dp against the 874 x 402 Figma frame
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val numeralSizeSp = (148f * scale).sp
        val horizontalPad = (62f * scale).dp
        val verticalPad = (20f * scale).dp

        val numeralStyle = remember(fontFamily, numeralSizeSp) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = numeralSizeSp,
                color = TockColors.DarkText,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        }

        val (digitSlotWidth, digitSlotHeight) = remember(numeralStyle, textMeasurer, density) {
            var maxW = 0
            var maxH = 0
            for (d in 0..9) {
                val res = textMeasurer.measure(text = d.toString(), style = numeralStyle)
                if (res.size.width > maxW) maxW = res.size.width
                if (res.size.height > maxH) maxH = res.size.height
            }
            with(density) {
                ceil(maxW * 1.04f).toInt().toDp() to ceil(maxH * 1.06f).toInt().toDp()
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPad, vertical = verticalPad),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top controls: Segmented Timer/Alarm selector + Yellow Set Timer / Set Alarm button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SegmentedModeSelector(
                    selectedMode = mode,
                    onSelectMode = { mode = it }
                )

                val canConfirm = if (mode == SettingMode.TIMER) {
                    timerDraft.hours > 0 || timerDraft.minutes > 0 || timerDraft.seconds > 0
                } else {
                    true
                }

                val confirmInteraction = remember { MutableInteractionSource() }
                val confirmScale = rememberTockPressScale(confirmInteraction, pressedScale = 0.96f)
                Button(
                    onClick = {
                        if (mode == SettingMode.TIMER) {
                            onConfirmTimer(timerDraft.hours, timerDraft.minutes, timerDraft.seconds)
                        } else {
                            onConfirmAlarm(alarmDraft.hours, alarmDraft.minutes, alarmDraft.seconds, repeatDays)
                        }
                    },
                    enabled = canConfirm,
                    interactionSource = confirmInteraction,
                    shape = RoundedCornerShape(100.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TockColors.SystemYellow,
                        contentColor = TockColors.DarkText,
                        disabledContainerColor = TockColors.LightGray,
                        disabledContentColor = TockColors.Gray
                    ),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = confirmScale.value
                            scaleY = confirmScale.value
                        }
                        .testTag("setting_confirm_button")
                ) {
                    Text(
                        text = mode.actionLabel,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            val activeDraft = if (mode == SettingMode.TIMER) timerDraft else alarmDraft

            // Three large two-digit scrollable columns: HH : MM : SS
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TwoDigitScrollColumn(
                    value = activeDraft.hours,
                    tensRange = if (mode == SettingMode.TIMER) 0..9 else 0..2,
                    onesRange = if (mode == SettingMode.ALARM && activeDraft.hours / 10 == 2) 0..3 else 0..9,
                    maxTotal = if (mode == SettingMode.TIMER) 99 else 23,
                    style = numeralStyle,
                    digitWidth = digitSlotWidth,
                    digitHeight = digitSlotHeight,
                    tagPrefix = "hours",
                    onValueChange = { nextHours ->
                        if (mode == SettingMode.TIMER) {
                            timerDraft = timerDraft.copy(hours = nextHours)
                        } else {
                            alarmDraft = alarmDraft.copy(hours = nextHours)
                        }
                    }
                )

                Text(
                    text = ":",
                    style = numeralStyle,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                TwoDigitScrollColumn(
                    value = activeDraft.minutes,
                    tensRange = 0..5,
                    onesRange = 0..9,
                    maxTotal = 59,
                    style = numeralStyle,
                    digitWidth = digitSlotWidth,
                    digitHeight = digitSlotHeight,
                    tagPrefix = "minutes",
                    onValueChange = { nextMinutes ->
                        if (mode == SettingMode.TIMER) {
                            timerDraft = timerDraft.copy(minutes = nextMinutes)
                        } else {
                            alarmDraft = alarmDraft.copy(minutes = nextMinutes)
                        }
                    }
                )

                Text(
                    text = ":",
                    style = numeralStyle,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                TwoDigitScrollColumn(
                    value = activeDraft.seconds,
                    tensRange = 0..5,
                    onesRange = 0..9,
                    maxTotal = 59,
                    style = numeralStyle,
                    digitWidth = digitSlotWidth,
                    digitHeight = digitSlotHeight,
                    tagPrefix = "seconds",
                    onValueChange = { nextSeconds ->
                        if (mode == SettingMode.TIMER) {
                            timerDraft = timerDraft.copy(seconds = nextSeconds)
                        } else {
                            alarmDraft = alarmDraft.copy(seconds = nextSeconds)
                        }
                    }
                )
            }

            // Optional repeating days for Alarm mode
            AnimatedVisibility(
                visible = mode == SettingMode.ALARM,
                enter = fadeIn(tween(420, easing = TockMotion.AppleEase)) +
                    expandVertically(tween(420, easing = TockMotion.AppleEase)),
                exit = fadeOut(tween(300, easing = TockMotion.AppleEase)) +
                    shrinkVertically(tween(340, easing = TockMotion.AppleEase))
            ) {
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WEEK_DAYS.forEach { (dayConst, label) ->
                        val selected = repeatDays.contains(dayConst)
                        val dayInteraction = remember { MutableInteractionSource() }
                        val dayScale = rememberTockPressScale(dayInteraction, pressedScale = 0.92f)
                        val dayBg by animateColorAsState(
                            targetValue = if (selected) TockColors.SystemYellow else TockColors.LightSurface,
                            animationSpec = tween(280, easing = TockMotion.AppleEase),
                            label = "repeatDayColor"
                        )
                        Surface(
                            shape = CircleShape,
                            color = dayBg,
                            modifier = Modifier
                                .size(34.dp)
                                .graphicsLayer {
                                    scaleX = dayScale.value
                                    scaleY = dayScale.value
                                }
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = dayInteraction,
                                    indication = null
                                ) {
                                    repeatDays = if (selected) repeatDays - dayConst else repeatDays + dayConst
                                }
                                .testTag("repeat_day_$dayConst")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TockColors.DarkText
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TwoDigitScrollColumn(
    value: Int,
    tensRange: IntRange,
    onesRange: IntRange,
    maxTotal: Int,
    style: TextStyle,
    digitWidth: Dp,
    digitHeight: Dp,
    tagPrefix: String,
    onValueChange: (Int) -> Unit
) {
    val tens = (value / 10).coerceIn(tensRange.first, tensRange.last)
    val ones = (value % 10).coerceIn(onesRange.first, onesRange.last)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ChevronHint(pointingUp = true)

        Row(verticalAlignment = Alignment.CenterVertically) {
            ScrollableDigitWheel(
                value = tens,
                range = tensRange,
                style = style,
                slotWidth = digitWidth,
                slotHeight = digitHeight,
                onValueChange = { newTens ->
                    val combined = (newTens * 10 + ones).coerceAtMost(maxTotal)
                    onValueChange(combined)
                },
                modifier = Modifier.testTag("${tagPrefix}_tens_wheel")
            )
            ScrollableDigitWheel(
                value = ones,
                range = onesRange,
                style = style,
                slotWidth = digitWidth,
                slotHeight = digitHeight,
                onValueChange = { newOnes ->
                    val combined = (tens * 10 + newOnes).coerceAtMost(maxTotal)
                    onValueChange(combined)
                },
                modifier = Modifier.testTag("${tagPrefix}_ones_wheel")
            )
        }

        ChevronHint(pointingUp = false)
    }
}

/**
 * Vertically scrollable single-digit wheel with snap fling behavior and ratcheting haptics.
 */
@Composable
private fun ScrollableDigitWheel(
    value: Int,
    range: IntRange,
    style: TextStyle,
    slotWidth: Dp,
    slotHeight: Dp,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val rangeCount = range.count().coerceAtLeast(1)
    val totalItems = 10_000
    val baseIndex = remember(range) {
        val mid = totalItems / 2
        mid - (mid % rangeCount)
    }

    val clampedValue = value.coerceIn(range.first, range.last)
    val initialIndex = baseIndex + (clampedValue - range.first)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapLayoutInfoProvider = remember(listState) { SnapLayoutInfoProvider(listState) }
    val decayAnimationSpec = rememberSplineBasedDecay<Float>()
    val snapFling = remember(snapLayoutInfoProvider, decayAnimationSpec) {
        snapFlingBehavior(
            snapLayoutInfoProvider = snapLayoutInfoProvider,
            decayAnimationSpec = decayAnimationSpec,
            snapAnimationSpec = spring(dampingRatio = 0.85f, stiffness = 580f)
        )
    }
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    // Sync wheel if value or range changes externally (e.g. Timer <-> Alarm mode switch)
    LaunchedEffect(clampedValue, range) {
        val currentIdx = listState.firstVisibleItemIndex
        val currentDigit = range.first + (currentIdx % rangeCount)
        if (currentDigit != clampedValue && !listState.isScrollInProgress) {
            listState.scrollToItem(baseIndex + (clampedValue - range.first))
        }
    }

    // Ratchet haptic + mechanical tick sound as the user scrolls past each snap stop
    LaunchedEffect(listState, range) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .map { idx -> range.first + (idx % rangeCount) }
            .distinctUntilChanged()
            .collect { snappedDigit ->
                if (listState.isScrollInProgress) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    TockAudioPlayer.playRatchetTick(context)
                }
                currentOnValueChange(snappedDigit)
            }
    }

    LazyColumn(
        state = listState,
        flingBehavior = snapFling,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(slotWidth)
            .height(slotHeight)
            .clipToBounds()
            .semantics { contentDescription = clampedValue.toString() }
    ) {
        items(count = totalItems) { index ->
            val digit = range.first + (index % rangeCount)
            Box(
                modifier = Modifier
                    .width(slotWidth)
                    .height(slotHeight),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = digit.toString(),
                    style = style,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SegmentedModeSelector(
    selectedMode: SettingMode,
    onSelectMode: (SettingMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = TockColors.LightSurface
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SettingMode.entries.forEach { item ->
                val isSelected = item == selectedMode
                val segInteraction = remember { MutableInteractionSource() }
                val segScale = rememberTockPressScale(segInteraction, pressedScale = 0.96f)
                val segBg by animateColorAsState(
                    targetValue = if (isSelected) TockColors.White else Color.Transparent,
                    animationSpec = tween(TockMotion.CONTROL_COLOR_MS, easing = TockMotion.AppleEase),
                    label = "modeSegmentBg"
                )
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = segBg,
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = segScale.value
                            scaleY = segScale.value
                        }
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(
                            interactionSource = segInteraction,
                            indication = null
                        ) { onSelectMode(item) }
                        .testTag("mode_segment_${item.name.lowercase()}")
                ) {
                    Text(
                        text = item.label,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        color = TockColors.DarkText,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/**
 * Non-interactive visual chevron hint indicating vertical scroll direction.
 */
@Composable
private fun ChevronHint(pointingUp: Boolean) {
    Box(
        modifier = Modifier.size(width = 48.dp, height = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                if (pointingUp) {
                    moveTo(w * 0.15f, h * 0.68f)
                    lineTo(w * 0.50f, h * 0.32f)
                    lineTo(w * 0.85f, h * 0.68f)
                } else {
                    moveTo(w * 0.15f, h * 0.32f)
                    lineTo(w * 0.50f, h * 0.68f)
                    lineTo(w * 0.85f, h * 0.32f)
                }
            }
            drawPath(
                path = path,
                color = TockColors.LightGray,
                style = Stroke(
                    width = 3.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
