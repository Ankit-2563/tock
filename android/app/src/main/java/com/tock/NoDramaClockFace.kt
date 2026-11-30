package com.tock

import android.content.res.AssetManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.min

private object NoDramaTokens {
    val BackgroundLight = Color(0xFFFEFEFE)
    val InkDark = Color(0xFF1C1C1E)
    const val FontAssetPath = "fonts/SFPRODISPLAYREGULAR.OTF"

    // Exact Figma frame proportions (874 x 402 landscape)
    const val RefWidth = 874f
    const val RefHeight = 402f
    const val HorizontalInsetRatio = 62f / RefWidth
    const val VerticalInsetRatio = 20f / RefHeight
}

@Composable
fun rememberNoDramaFontFamily(): FontFamily {
    val context = LocalContext.current
    return remember(context.assets) {
        loadNoDramaFontFamily(context.assets)
    }
}

internal fun loadNoDramaFontFamily(assetManager: AssetManager): FontFamily {
    return FontFamily(
        Font(
            path = NoDramaTokens.FontAssetPath,
            assetManager = assetManager,
            weight = FontWeight.Normal
        )
    )
}

/**
 * Full-screen minimal "No Drama" clock face matching the Figma specification:
 * - #FEFEFE light background
 * - #1C1C1E SF Pro Display Regular (400) numerals (244px on 874x402)
 * - Fixed-width odometer rolling digits with zero horizontal layout shift
 * - Upper-right AM/PM indicator (40px on 874x402), hidden in 24-hour mode
 */
@Composable
fun NoDramaClockFace(
    timeState: ClockTimeState,
    modifier: Modifier = Modifier,
    animateDigits: Boolean = true,
    fontFamily: FontFamily = rememberNoDramaFontFamily()
) {
    val timeDescription = buildString {
        append(timeState.hourTens)
        append(timeState.hourOnes)
        append(':')
        append(timeState.minuteTens)
        append(timeState.minuteOnes)
        if (timeState.period != null) {
            append(' ')
            append(timeState.period)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(NoDramaTokens.BackgroundLight)
            .testTag("no_drama_clock_face")
            .semantics { contentDescription = timeDescription }
    ) {
        val screenW = maxWidth
        val screenH = maxHeight

        val horizontalPad = screenW * NoDramaTokens.HorizontalInsetRatio
        val verticalPad = screenH * NoDramaTokens.VerticalInsetRatio

        val density = LocalDensity.current
        val screenWPx = with(density) { screenW.toPx() }
        val screenHPx = with(density) { screenH.toPx() }
        val scale = min(screenWPx / NoDramaTokens.RefWidth, screenHPx / NoDramaTokens.RefHeight)

        // Exact Figma sizes: 244px main time, 40px AM/PM on 874x402 frame
        val mainFontSizeSp = with(density) { (244f * scale).coerceAtLeast(16f).toSp() }
        val periodFontSizeSp = with(density) { (40f * scale).coerceAtLeast(10f).toSp() }

        val colonCenterOffset = with(density) { (14f * scale).toDp() }
        val periodTopPad = with(density) { (12f * scale).toDp() }
        val periodEndPad = with(density) { (8f * scale).toDp() }

        val mainTextStyle = remember(fontFamily, mainFontSizeSp) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = mainFontSizeSp,
                color = NoDramaTokens.InkDark,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        }

        val periodTextStyle = remember(fontFamily, periodFontSizeSp) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = periodFontSizeSp,
                color = NoDramaTokens.InkDark,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPad, vertical = verticalPad)
        ) {
            RollingTimeDisplay(
                timeState = timeState,
                style = mainTextStyle,
                animate = animateDigits,
                colonVerticalOffset = colonCenterOffset,
                modifier = Modifier.align(Alignment.Center)
            )

            // Upper-right AM/PM indicator (hidden in 24-hour mode)
            AnimatedVisibility(
                visible = timeState.period != null,
                enter = fadeIn(tween(durationMillis = 200)),
                exit = fadeOut(tween(durationMillis = 160)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = periodTopPad, end = periodEndPad)
            ) {
                Text(
                    text = timeState.period.orEmpty(),
                    style = periodTextStyle,
                    modifier = Modifier.testTag("no_drama_period")
                )
            }
        }
    }
}
