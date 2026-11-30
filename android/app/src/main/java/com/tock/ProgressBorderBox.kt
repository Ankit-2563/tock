package com.tock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Rounded rectangular progress border matching the Figma reference:
 *
 * - Open top-center gap (~396 dp on the reference frame) for the bell + time indicator
 * - Clockwise progress from the right edge of the top gap → right side → bottom → left → back to left edge of the gap
 * - Smooth 4-color progression: Green → Yellow → Orange → Red
 * - The gap is "cut" – the rounded rectangle path simply stops short of the gap zone on both ends.
 */
@Composable
fun ProgressBorderBox(
    progress: Float,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 12.dp,
    cornerRadius: Dp = 36.dp,
    topGapWidth: Dp = 396.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val clampedTarget = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clampedTarget,
        animationSpec = tween(durationMillis = 260),
        label = "progressBorderStroke"
    )
    val activeColor = progressColorForRatio(animatedProgress)

    Box(
        modifier = modifier
            .testTag("progress_border_box")
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = clampedTarget,
                    range = 0f..1f
                )
            }
            .drawWithCache {
                val strokePx = strokeWidth.toPx()
                val halfStroke = strokePx / 2f
                val left = halfStroke
                val top = halfStroke
                val right = size.width - halfStroke
                val bottom = size.height - halfStroke
                val r = cornerRadius.toPx().coerceAtMost(minOf(right - left, bottom - top) / 2f)
                val centerX = (left + right) / 2f

                // ── Compute the gap ───────────────────────────────────────────
                // If topGapWidth is 0 → no gap (closed loop minus a tiny break).
                // Otherwise, the gap spans topGapWidth centred on the top edge.
                val maxGap = ((right - left) - r * 2f - 16f).coerceAtLeast(0f)
                val halfGap = if (topGapWidth.value <= 0f) {
                    0f
                } else {
                    (topGapWidth.toPx() / 2f).coerceAtMost(maxGap / 2f)
                }

                // ── Build the open-ended track path (clockwise from right-of-gap) ─
                val openTrackPath = Path().apply {
                    // Start at the RIGHT edge of the gap, on the top horizontal line
                    moveTo(centerX + halfGap, top)
                    // → top-right straight segment
                    lineTo(right - r, top)
                    // ↘ top-right corner arc (90°)
                    arcTo(
                        rect = Rect(right - 2f * r, top, right, top + 2f * r),
                        startAngleDegrees = -90f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    // ↓ right straight
                    lineTo(right, bottom - r)
                    // ↙ bottom-right corner arc (90°)
                    arcTo(
                        rect = Rect(right - 2f * r, bottom - 2f * r, right, bottom),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    // ← bottom straight
                    lineTo(left + r, bottom)
                    // ↖ bottom-left corner arc (90°)
                    arcTo(
                        rect = Rect(left, bottom - 2f * r, left + 2f * r, bottom),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    // ↑ left straight
                    lineTo(left, top + r)
                    // ↗ top-left corner arc (90°)
                    arcTo(
                        rect = Rect(left, top, left + 2f * r, top + 2f * r),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    // → back to the LEFT edge of the gap
                    lineTo(centerX - halfGap, top)
                }

                val measure = PathMeasure().apply { setPath(openTrackPath, false) }
                val totalLength = measure.length
                val trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                val segmentPath = Path()

                onDrawBehind {
                    // Background track (light gray)
                    drawPath(
                        path = openTrackPath,
                        color = TockColors.LightGray,
                        style = trackStroke
                    )

                    // Active progress segment
                    val sweepLen = totalLength * animatedProgress
                    if (sweepLen > 0.5f && totalLength > 0f) {
                        segmentPath.reset()
                        measure.getSegment(0f, sweepLen, segmentPath, true)
                        drawPath(
                            path = segmentPath,
                            color = activeColor,
                            style = trackStroke
                        )
                    }
                }
            }
            .padding(strokeWidth + 12.dp)   // slightly more inner breathing room
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
        }
    }
}
