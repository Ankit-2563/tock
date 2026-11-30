package com.tock

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.min

private object ScreenTimeColors {
    val BarVeryLow = Color(0xFFEBEBF0)
    val BarLow = Color(0xFFE5E5EA)
    val BarLowMid = Color(0xFFD8D8DC)
    val BarMedium = Color(0xFF7C7C80)
    val BarHigh = Color(0xFF444446)
    val BarPeak = Color(0xFF1C1C1E)
}

private fun barColorForNormalized(value: Float): Color = when {
    value >= 0.82f -> ScreenTimeColors.BarPeak
    value >= 0.58f -> ScreenTimeColors.BarHigh
    value >= 0.34f -> ScreenTimeColors.BarMedium
    value >= 0.20f -> ScreenTimeColors.BarLowMid
    value >= 0.08f -> ScreenTimeColors.BarLow
    else -> ScreenTimeColors.BarVeryLow
}

@Composable
fun ScreenTimeScreen(
    onSwipeUpToClose: () -> Unit,
    modifier: Modifier = Modifier,
    overrideData: ScreenTimeData? = null
) {
    val context = LocalContext.current
    var selectedPeriod by remember { mutableStateOf(ScreenTimePeriod.TODAY) }
    var screenTimeData by remember {
        mutableStateOf(overrideData ?: ScreenTimeRepository.loadScreenTime(context, selectedPeriod))
    }

    LaunchedEffect(selectedPeriod, overrideData) {
        screenTimeData = overrideData ?: ScreenTimeRepository.loadScreenTime(context, selectedPeriod)
    }

    val fontFamily = rememberNoDramaFontFamily()
    var dragAccumulated by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .pointerInput(onSwipeUpToClose) {
                detectTapGestures(onDoubleTap = { onSwipeUpToClose() })
            }
            .pointerInput(onSwipeUpToClose) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulated = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragAccumulated += dragAmount
                        if (dragAccumulated < -96f) {
                            dragAccumulated = 0f
                            onSwipeUpToClose()
                        }
                    }
                )
            }
            .testTag("screen_time_screen")
    ) {
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val horizontalPad = (62f * scale).dp
        val verticalPad = (20f * scale).dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPad, vertical = verticalPad)
        ) {
            // Top Row: Time Saved header + Today/Week/Month segmented selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = (28f * scale).dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column {
                    Text(
                        text = "Time Saved",
                        fontFamily = fontFamily,
                        fontSize = (20f * scale).sp,
                        color = TockColors.Gray
                    )
                    Spacer(modifier = Modifier.height((8f * scale).dp))
                    Text(
                        text = formatScreenTimeDuration(screenTimeData.totalMinutes),
                        fontFamily = fontFamily,
                        fontSize = (48f * scale).sp,
                        fontWeight = FontWeight.Normal,
                        color = TockColors.DarkText,
                        modifier = Modifier.testTag("screen_time_total")
                    )
                    Spacer(modifier = Modifier.height((6f * scale).dp))
                    ComparisonSubtitle(
                        period = selectedPeriod,
                        data = screenTimeData,
                        fontSizeSp = 16f * scale,
                        fontFamily = fontFamily
                    )
                }

                ScreenTimePeriodSelector(
                    selected = selectedPeriod,
                    onSelect = { selectedPeriod = it },
                    scale = scale
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Bar Chart with 4 dashed horizontal guide lines (no zero bars drawn)
            ScreenTimeBarChart(
                bars = screenTimeData.bars,
                scale = scale,
                modifier = Modifier
                    .fillMaxWidth()
                    .height((160f * scale).dp)
            )

            Spacer(modifier = Modifier.height((8f * scale).dp))

            // X-axis labels
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                screenTimeData.axisLabels.forEach { label ->
                    Text(
                        text = label,
                        fontFamily = fontFamily,
                        fontSize = (14f * scale).sp,
                        color = TockColors.Gray
                    )
                }
            }

            Spacer(modifier = Modifier.height((16f * scale).dp))
        }
    }
}

@Composable
private fun ComparisonSubtitle(
    period: ScreenTimePeriod,
    data: ScreenTimeData,
    fontSizeSp: Float,
    fontFamily: androidx.compose.ui.text.font.FontFamily
) {
    val text = if (period == ScreenTimePeriod.TODAY && data.deltaPercent != null) {
        val delta = data.deltaPercent
        val isMore = delta >= 0
        val pctText = "${abs(delta)}% ${if (isMore) "more" else "less"}"
        val color = if (isMore) TockColors.SystemGreen else TockColors.SystemRed
        buildAnnotatedString {
            append("Today ")
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium)) {
                append(pctText)
            }
            append(" than yesterday")
        }
    } else {
        buildAnnotatedString {
            append("${period.label} focus time while Tock was active")
        }
    }

    Text(
        text = text,
        fontFamily = fontFamily,
        fontSize = fontSizeSp.sp,
        color = TockColors.Gray
    )
}

@Composable
private fun ScreenTimePeriodSelector(
    selected: ScreenTimePeriod,
    onSelect: (ScreenTimePeriod) -> Unit,
    scale: Float
) {
    Surface(
        shape = RoundedCornerShape(100.dp),
        color = TockColors.LightSurface
    ) {
        Row(
            modifier = Modifier.padding((4f * scale).dp),
            horizontalArrangement = Arrangement.spacedBy((4f * scale).dp)
        ) {
            ScreenTimePeriod.entries.forEach { period ->
                val isSelected = period == selected
                val pillInteraction = remember { MutableInteractionSource() }
                val pillScale = rememberTockPressScale(pillInteraction, pressedScale = 0.96f)
                val pillBg by animateColorAsState(
                    targetValue = if (isSelected) TockColors.White else Color.Transparent,
                    animationSpec = tween(TockMotion.CONTROL_COLOR_MS, easing = TockMotion.AppleEase),
                    label = "screenTimePeriodBg"
                )
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = pillBg,
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = pillScale.value
                            scaleY = pillScale.value
                        }
                        .clip(RoundedCornerShape(100.dp))
                        .clickable(
                            interactionSource = pillInteraction,
                            indication = null
                        ) { onSelect(period) }
                        .testTag("screen_time_period_${period.name.lowercase()}")
                ) {
                    Text(
                        text = period.label,
                        fontSize = (14f * scale).coerceAtLeast(11f).sp,
                        fontWeight = FontWeight.Normal,
                        color = TockColors.DarkText,
                        modifier = Modifier.padding(
                            horizontal = (14f * scale).coerceAtLeast(10f).dp,
                            vertical = (6f * scale).coerceAtLeast(4f).dp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenTimeBarChart(
    bars: List<Float>,
    scale: Float,
    modifier: Modifier = Modifier
) {
    val animatedBars = bars.map { target ->
        val animated by animateFloatAsState(
            targetValue = target.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 440, easing = TockMotion.AppleEase),
            label = "screenTimeBar"
        )
        animated
    }

    Canvas(modifier = modifier.testTag("screen_time_chart")) {
        val w = size.width
        val h = size.height
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
        val guideColor = TockColors.LightGray

        // 4 dashed horizontal guide lines matching Figma
        val linePositions = listOf(0.05f, 0.35f, 0.65f, 0.92f)
        for (pos in linePositions) {
            val y = h * pos
            drawLine(
                color = guideColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashEffect
            )
        }

        val count = animatedBars.size.coerceAtLeast(1)
        val totalGapRatio = 0.34f
        val barWidth = (w * (1f - totalGapRatio)) / count
        val gap = if (count > 1) (w * totalGapRatio) / (count - 1) else 0f
        val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())

        animatedBars.forEachIndexed { index, value ->
            if (value <= 0.005f) return@forEachIndexed
            val x = index * (barWidth + gap)
            val barH = (h * 0.92f * value).coerceAtLeast(4.dp.toPx())
            val y = h - barH
            drawRoundRect(
                color = barColorForNormalized(value),
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = corner
            )
        }
    }
}
