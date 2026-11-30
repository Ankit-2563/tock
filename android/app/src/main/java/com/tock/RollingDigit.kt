package com.tock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * Single odometer-style rolling digit inside a fixed-width, clipped slot.
 * Frame-rate translation is deferred to [graphicsLayer] so no recomposition or
 * relayout occurs during the roll.
 */
@Composable
fun RollingDigit(
    digit: Int,
    style: TextStyle,
    slotWidth: Dp,
    slotHeight: Dp,
    modifier: Modifier = Modifier,
    animate: Boolean = true
) {
    var previousDigit by remember { mutableIntStateOf(digit) }
    var currentDigit by remember { mutableIntStateOf(digit) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(digit, animate) {
        if (digit == currentDigit) return@LaunchedEffect
        if (!animate) {
            previousDigit = digit
            currentDigit = digit
            progress.snapTo(1f)
        } else {
            previousDigit = currentDigit
            currentDigit = digit
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.90f,
                    stiffness = 280f
                )
            )
            previousDigit = currentDigit
        }
    }

    val density = LocalDensity.current
    val rollDistancePx = with(density) { slotHeight.toPx() }

    Box(
        modifier = modifier
            .width(slotWidth)
            .height(slotHeight)
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        if (progress.value < 1f && previousDigit != currentDigit) {
            Text(
                text = previousDigit.toString(),
                style = style,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = -progress.value * rollDistancePx
                    }
            )
        }

        Text(
            text = currentDigit.toString(),
            style = style,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - progress.value) * rollDistancePx
                }
        )
    }
}

/**
 * Fixed-width single-line HH:MM display composed of four independent [RollingDigit] slots
 * and a fixed-width centered colon slot, eliminating any horizontal layout shifting.
 */
@Composable
fun RollingTimeDisplay(
    timeState: ClockTimeState,
    style: TextStyle,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    colonVerticalOffset: Dp = 0.dp
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val (digitSlotWidth, colonSlotWidth, slotHeight) = remember(style, textMeasurer, density) {
        var maxDigitWidthPx = 0
        var maxDigitHeightPx = 0
        for (d in 0..9) {
            val result = textMeasurer.measure(text = d.toString(), style = style)
            if (result.size.width > maxDigitWidthPx) maxDigitWidthPx = result.size.width
            if (result.size.height > maxDigitHeightPx) maxDigitHeightPx = result.size.height
        }
        val colonResult = textMeasurer.measure(text = ":", style = style)
        val colonWidthPx = maxOf(colonResult.size.width, (maxDigitWidthPx * 0.45f).toInt())

        with(density) {
            Triple(
                ceil(maxDigitWidthPx * 1.06f).toInt().toDp(),
                ceil(colonWidthPx * 1.10f).toInt().toDp(),
                ceil(maxDigitHeightPx * 1.12f).toInt().toDp()
            )
        }
    }

    Row(
        modifier = modifier.testTag("rolling_time_display"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        RollingDigit(
            digit = timeState.hourTens,
            style = style,
            slotWidth = digitSlotWidth,
            slotHeight = slotHeight,
            animate = animate,
            modifier = Modifier.testTag("digit_hour_tens")
        )
        RollingDigit(
            digit = timeState.hourOnes,
            style = style,
            slotWidth = digitSlotWidth,
            slotHeight = slotHeight,
            animate = animate,
            modifier = Modifier.testTag("digit_hour_ones")
        )
        Box(
            modifier = Modifier
                .width(colonSlotWidth)
                .height(slotHeight),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = ":",
                style = style,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = colonVerticalOffset)
            )
        }
        RollingDigit(
            digit = timeState.minuteTens,
            style = style,
            slotWidth = digitSlotWidth,
            slotHeight = slotHeight,
            animate = animate,
            modifier = Modifier.testTag("digit_minute_tens")
        )
        RollingDigit(
            digit = timeState.minuteOnes,
            style = style,
            slotWidth = digitSlotWidth,
            slotHeight = slotHeight,
            animate = animate,
            modifier = Modifier.testTag("digit_minute_ones")
        )
    }
}
