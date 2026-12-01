package com.tock

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * "No Drama Media Controls" screen matching the 874x402 Figma layout:
 * - #FEFEFE clean background
 * - Left: 196dp squircle album art with 1dp #EBEBF0 border + soft 4% drop shadow
 * - Right:
 *   - Top pills: [Now Playing] + [Device Output ▾]
 *   - Track title (36sp #1C1C1E) & Artist (20sp #6C6C70)
 *   - Interactive seek bar (#0F0F0F fill over #D8D8DC track) + timestamps (1:24 / 3:33)
 *   - Controls: Shuffle, Previous, Play/Pause, Next, Repeat + Volume button (with popup slider)
 */
@Composable
fun MediaPlayerScreen(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mediaState by TockMediaRepository.state.collectAsStateWithLifecycle()
    val fontFamily = rememberNoDramaFontFamily()

    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatEnabled by remember { mutableStateOf(false) }
    var showVolumeSlider by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    // Refresh MediaSession on launch and whenever returning from Settings
    LaunchedEffect(context) {
        TockMediaRepository.refresh(context)
    }
    DisposableEffect(lifecycleOwner, context) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                TockMediaRepository.refresh(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // Live position ticker while playing
    LaunchedEffect(mediaState.isPlaying, mediaState.positionMs, mediaState.lastPositionUpdateMs) {
        while (true) {
            nowElapsedMs = SystemClock.elapsedRealtime()
            TockMediaRepository.refreshVolumeAndDevice(context)
            delay(if (mediaState.isPlaying) 500L else 2000L)
        }
    }

    var dragX by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onDismiss() })
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onHorizontalDrag = { _, delta ->
                        dragX += delta
                        if (dragX < -96f) {
                            dragX = 0f
                            onDismiss()
                        }
                    }
                )
            }
            .testTag("media_player_screen")
    ) {
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val outerPadH = (62f * scale).dp
        val outerPadTop = (62f * scale).dp
        val outerPadBottom = (44f * scale).dp
        val artSize = (196f * scale).dp
        val artRadius = (28f * scale).dp
        val artGap = (48f * scale).dp

        val currentPosMs = if (isScrubbing && mediaState.durationMs > 0L) {
            (scrubFraction * mediaState.durationMs).toLong()
        } else {
            mediaState.currentPositionMs(nowElapsedMs)
        }
        val durationMs = mediaState.durationMs
        val progressFraction = if (durationMs > 0L) {
            (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = outerPadH,
                    end = outerPadH,
                    top = outerPadTop,
                    bottom = outerPadBottom
                ),
            verticalAlignment = Alignment.Top
        ) {
            // Left: Album Art (196x196 squircle, 1dp #EBEBF0 border, 4% drop shadow)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(artSize)
                    .drawBehind {
                        val shadowColor = Color.Black.copy(alpha = 0.04f).toArgb()
                        val offsetY = (5f * scale).dp.toPx()
                        val blurPx = (5f * scale).dp.toPx()
                        val cornerPx = artRadius.toPx()
                        drawIntoCanvas { canvas ->
                            val paint = Paint().apply {
                                asFrameworkPaint().apply {
                                    isAntiAlias = true
                                    color = shadowColor
                                    maskFilter = android.graphics.BlurMaskFilter(
                                        blurPx,
                                        android.graphics.BlurMaskFilter.Blur.NORMAL
                                    )
                                }
                            }
                            canvas.drawRoundRect(
                                left = 0f,
                                top = offsetY,
                                right = size.width,
                                bottom = size.height + offsetY,
                                radiusX = cornerPx,
                                radiusY = cornerPx,
                                paint = paint
                            )
                        }
                    }
                    .clip(RoundedCornerShape(artRadius))
                    .background(Color(0xFFF2F2F7))
                    .border(1.dp, TockColors.LightSurface, RoundedCornerShape(artRadius))
            ) {
                val art = mediaState.albumArt
                if (art != null) {
                    Image(
                        bitmap = art,
                        contentDescription = mediaState.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    MusicNotePlaceholder(size = (56f * scale).dp)
                }
            }

            Spacer(modifier = Modifier.width(artGap))

            // Right: Pills, Title/Artist, Scrubber, Controls + Volume
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Row: [Now Playing] pill + [Device Output ▾] pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Now Playing pill (or Enable Media Access if permission not granted)
                    val isSpotify = mediaState.packageName.contains("spotify", ignoreCase = true)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((10f * scale).dp),
                        modifier = Modifier
                            .height((32f * scale).dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(TockColors.LightSurface)
                            .clickable {
                                if (!mediaState.hasPermission) {
                                    TockMediaRepository.openNotificationAccessSettings(context)
                                } else {
                                    TockMediaRepository.refresh(context)
                                }
                            }
                            .padding(horizontal = (14f * scale).dp)
                    ) {
                        SpotifyBadgeIcon(
                            size = (16f * scale).dp,
                            isSpotify = isSpotify
                        )
                        Text(
                            text = if (mediaState.hasPermission) "Now Playing" else "Enable Media Access",
                            fontFamily = fontFamily,
                            fontSize = (14f * scale).sp,
                            color = TockColors.DarkText
                        )
                    }

                    // Output Device pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((10f * scale).dp),
                        modifier = Modifier
                            .height((40f * scale).dp)
                            .widthIn(max = (220f * scale).dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(TockColors.LightSurface)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                TockMediaRepository.openOutputSwitcher(context)
                            }
                            .padding(horizontal = (14f * scale).dp)
                    ) {
                        PhoneOutputIcon(size = (18f * scale).dp)
                        Text(
                            text = mediaState.outputDeviceName,
                            fontFamily = fontFamily,
                            fontSize = (14f * scale).sp,
                            color = TockColors.DarkText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        ChevronDownIcon(size = (14f * scale).dp)
                    }
                }

                // Track Title + Artist
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = mediaState.title,
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = (36f * scale).sp,
                        color = TockColors.DarkText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height((4f * scale).dp))
                    Text(
                        text = if (!mediaState.hasPermission) {
                            "Tap 'Enable Media Access' above to sync Spotify"
                        } else if (mediaState.artist.isNotEmpty()) {
                            mediaState.artist
                        } else {
                            "Play something on your phone"
                        },
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = (20f * scale).sp,
                        color = TockColors.Gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Scrubber + Controls Row (337dp track width on Figma, fills left of volume)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        // Interactive Progress Bar
                        var barWidthPx by remember { mutableFloatStateOf(1f) }
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((20f * scale).dp)
                                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                                .pointerInput(durationMs) {
                                    detectTapGestures { offset ->
                                        if (durationMs > 0L) {
                                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                            TockMediaRepository.seekTo((frac * durationMs).toLong())
                                        }
                                    }
                                }
                                .pointerInput(durationMs) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { startOffset ->
                                            if (durationMs > 0L) {
                                                isScrubbing = true
                                                scrubFraction = (startOffset.x / barWidthPx).coerceIn(0f, 1f)
                                            }
                                        },
                                        onHorizontalDrag = { change, _ ->
                                            if (durationMs > 0L) {
                                                change.consume()
                                                scrubFraction = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                                            }
                                        },
                                        onDragEnd = {
                                            if (isScrubbing && durationMs > 0L) {
                                                TockMediaRepository.seekTo((scrubFraction * durationMs).toLong())
                                            }
                                            isScrubbing = false
                                        },
                                        onDragCancel = { isScrubbing = false }
                                    )
                                }
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((8f * scale).dp)
                            ) {
                                val trackH = (4f * scale).dp.toPx()
                                val cy = size.height / 2f
                                val thumbR = (4f * scale).dp.toPx()
                                val fillW = (size.width * progressFraction).coerceIn(0f, size.width)

                                // Inactive track (#D8D8DC)
                                drawRoundRect(
                                    color = Color(0xFFD8D8DC),
                                    topLeft = Offset(0f, cy - trackH / 2f),
                                    size = Size(size.width, trackH),
                                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                                )
                                // Active fill (#0F0F0F)
                                if (fillW > 0f) {
                                    drawRoundRect(
                                        color = Color(0xFF0F0F0F),
                                        topLeft = Offset(0f, cy - trackH / 2f),
                                        size = Size(fillW, trackH),
                                        cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                                    )
                                }
                                // Thumb dot (#0F0F0F)
                                drawCircle(
                                    color = Color(0xFF0F0F0F),
                                    radius = thumbR,
                                    center = Offset(fillW.coerceIn(thumbR, size.width - thumbR), cy)
                                )
                            }
                        }

                        // Timestamps
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatMediaTime(currentPosMs),
                                fontFamily = fontFamily,
                                fontSize = (14f * scale).sp,
                                color = TockColors.Gray
                            )
                            Text(
                                text = formatMediaTime(durationMs),
                                fontFamily = fontFamily,
                                fontSize = (14f * scale).sp,
                                color = TockColors.Gray
                            )
                        }

                        Spacer(modifier = Modifier.height((18f * scale).dp))

                        // Transport controls: Shuffle, Previous, Play/Pause, Next, Repeat
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MediaControlButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    shuffleEnabled = !shuffleEnabled
                                }
                            ) {
                                ShuffleIcon(
                                    size = (24f * scale).dp,
                                    tint = if (shuffleEnabled) TockColors.DarkText else TockColors.Gray
                                )
                            }

                            MediaControlButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    TockMediaRepository.skipPrevious(context)
                                }
                            ) {
                                SkipPrevIcon(size = (32f * scale).dp, tint = TockColors.DarkText)
                            }

                            MediaControlButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    TockMediaRepository.togglePlayPause(context)
                                }
                            ) {
                                PlayPauseIcon(
                                    size = (42f * scale).dp,
                                    isPlaying = mediaState.isPlaying,
                                    tint = TockColors.DarkText
                                )
                            }

                            MediaControlButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    TockMediaRepository.skipNext(context)
                                }
                            ) {
                                SkipNextIcon(size = (32f * scale).dp, tint = TockColors.DarkText)
                            }

                            MediaControlButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    repeatEnabled = !repeatEnabled
                                }
                            ) {
                                RepeatIcon(
                                    size = (22f * scale).dp,
                                    tint = if (repeatEnabled) TockColors.DarkText else TockColors.Gray
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width((48f * scale).dp))

                    // Rightmost: Volume icon (toggles volume slider pill)
                    Box(contentAlignment = Alignment.BottomEnd) {
                        MediaControlButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showVolumeSlider = !showVolumeSlider
                            }
                        ) {
                            VolumeHighIcon(size = (26f * scale).dp, tint = TockColors.DarkText)
                        }
                    }
                }
            }
        }

        // Inline Volume Slider Overlay when Volume icon is tapped
        AnimatedVisibility(
            visible = showVolumeSlider,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = outerPadH, bottom = outerPadBottom + (46f * scale).dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .width((210f * scale).dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(TockColors.LightSurface)
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                VolumeHighIcon(size = 18.dp, tint = TockColors.Gray)
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = mediaState.volumeFraction,
                    onValueChange = { TockMediaRepository.setVolumeFraction(context, it) },
                    colors = SliderDefaults.colors(
                        thumbColor = TockColors.DarkText,
                        activeTrackColor = TockColors.DarkText,
                        inactiveTrackColor = Color(0xFFD8D8DC)
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun MediaControlButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = rememberTockPressScale(interaction, pressedScale = 0.88f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(6.dp)
    ) {
        content()
    }
}

private fun formatMediaTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "$mins:${secs.toString().padStart(2, '0')}"
}

// ── Vector Icons matching Figma specs ─────────────────────────────────────────

@Composable
private fun SpotifyBadgeIcon(size: Dp, isSpotify: Boolean) {
    Canvas(modifier = Modifier.size(size)) {
        val bgColor = if (isSpotify) Color(0xFF1ED760) else Color(0xFF1C1C1E)
        drawCircle(color = bgColor)
        val w = this.size.width
        val h = this.size.height
        // Three curved sound waves
        for (i in 0..2) {
            val yFrac = 0.36f + i * 0.14f
            val inset = 0.22f + i * 0.05f
            val arcPath = Path().apply {
                moveTo(w * inset, h * yFrac)
                quadraticTo(w * 0.50f, h * (yFrac - 0.10f), w * (1f - inset), h * yFrac)
            }
            drawPath(
                path = arcPath,
                color = if (isSpotify) Color.Black else Color.White,
                style = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
private fun PhoneOutputIcon(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.08f
        drawRoundRect(
            color = Color(0xFF6C6C70),
            topLeft = Offset(w * 0.27f, h * 0.10f),
            size = Size(w * 0.46f, h * 0.80f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = Stroke(width = stroke)
        )
        drawLine(
            color = Color(0xFF6C6C70),
            start = Offset(w * 0.42f, h * 0.22f),
            end = Offset(w * 0.58f, h * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = Color(0xFF6C6C70),
            radius = stroke * 0.6f,
            center = Offset(w * 0.50f, h * 0.77f)
        )
    }
}

@Composable
private fun ChevronDownIcon(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.25f, h * 0.38f)
            lineTo(w * 0.50f, h * 0.63f)
            lineTo(w * 0.75f, h * 0.38f)
        }
        drawPath(
            path = p,
            color = Color(0xFF6C6C70),
            style = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun PlayPauseIcon(size: Dp, isPlaying: Boolean, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (isPlaying) {
            val barW = w * 0.20f
            val barH = h * 0.62f
            val top = (h - barH) / 2f
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.24f, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f)
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.56f, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f)
            )
        } else {
            val p = Path().apply {
                moveTo(w * 0.28f, h * 0.18f)
                lineTo(w * 0.80f, h * 0.50f)
                lineTo(w * 0.28f, h * 0.82f)
                close()
            }
            drawPath(path = p, color = tint)
        }
    }
}

@Composable
private fun SkipPrevIcon(size: Dp, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.11f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.18f, h * 0.20f),
            size = Size(barW, h * 0.60f),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
        val p = Path().apply {
            moveTo(w * 0.82f, h * 0.19f)
            lineTo(w * 0.34f, h * 0.50f)
            lineTo(w * 0.82f, h * 0.81f)
            close()
        }
        drawPath(path = p, color = tint)
    }
}

@Composable
private fun SkipNextIcon(size: Dp, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.18f, h * 0.19f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.18f, h * 0.81f)
            close()
        }
        drawPath(path = p, color = tint)
        val barW = w * 0.11f
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.71f, h * 0.20f),
            size = Size(barW, h * 0.60f),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
    }
}

@Composable
private fun ShuffleIcon(size: Dp, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.08f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p1 = Path().apply {
            moveTo(w * 0.14f, h * 0.72f)
            lineTo(w * 0.36f, h * 0.72f)
            lineTo(w * 0.64f, h * 0.28f)
            lineTo(w * 0.86f, h * 0.28f)
        }
        val p2 = Path().apply {
            moveTo(w * 0.14f, h * 0.28f)
            lineTo(w * 0.36f, h * 0.28f)
            lineTo(w * 0.64f, h * 0.72f)
            lineTo(w * 0.86f, h * 0.72f)
        }
        drawPath(p1, color = tint, style = stroke)
        drawPath(p2, color = tint, style = stroke)
        // Arrow heads
        val a1 = Path().apply {
            moveTo(w * 0.76f, h * 0.18f)
            lineTo(w * 0.87f, h * 0.28f)
            lineTo(w * 0.76f, h * 0.38f)
        }
        val a2 = Path().apply {
            moveTo(w * 0.76f, h * 0.62f)
            lineTo(w * 0.87f, h * 0.72f)
            lineTo(w * 0.76f, h * 0.82f)
        }
        drawPath(a1, color = tint, style = stroke)
        drawPath(a2, color = tint, style = stroke)
    }
}

@Composable
private fun RepeatIcon(size: Dp, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val loop = Path().apply {
            moveTo(w * 0.20f, h * 0.45f)
            lineTo(w * 0.20f, h * 0.28f)
            lineTo(w * 0.82f, h * 0.28f)
            lineTo(w * 0.82f, h * 0.72f)
            lineTo(w * 0.48f, h * 0.72f)
        }
        drawPath(loop, color = tint, style = stroke)
        val arrow = Path().apply {
            moveTo(w * 0.58f, h * 0.60f)
            lineTo(w * 0.46f, h * 0.72f)
            lineTo(w * 0.58f, h * 0.84f)
        }
        drawPath(arrow, color = tint, style = stroke)
    }
}

@Composable
private fun VolumeHighIcon(size: Dp, tint: Color) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.08f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val speaker = Path().apply {
            moveTo(w * 0.14f, h * 0.40f)
            lineTo(w * 0.30f, h * 0.40f)
            lineTo(w * 0.50f, h * 0.22f)
            lineTo(w * 0.50f, h * 0.78f)
            lineTo(w * 0.30f, h * 0.60f)
            lineTo(w * 0.14f, h * 0.60f)
            close()
        }
        drawPath(speaker, color = tint, style = stroke)
        // Two sound arcs
        val arc1 = Path().apply {
            moveTo(w * 0.64f, h * 0.36f)
            quadraticTo(w * 0.74f, h * 0.50f, w * 0.64f, h * 0.64f)
        }
        val arc2 = Path().apply {
            moveTo(w * 0.76f, h * 0.26f)
            quadraticTo(w * 0.90f, h * 0.50f, w * 0.76f, h * 0.74f)
        }
        drawPath(arc1, color = tint, style = stroke)
        drawPath(arc2, color = tint, style = stroke)
    }
}

@Composable
private fun MusicNotePlaceholder(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val c = Color(0xFFAEAEB2)
        drawCircle(color = c, radius = w * 0.14f, center = Offset(w * 0.32f, h * 0.72f))
        drawCircle(color = c, radius = w * 0.14f, center = Offset(w * 0.72f, h * 0.64f))
        val stemStroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(w * 0.44f, h * 0.70f)
            lineTo(w * 0.44f, h * 0.24f)
            lineTo(w * 0.84f, h * 0.16f)
            lineTo(w * 0.84f, h * 0.62f)
        }
        drawPath(p, color = c, style = stemStroke)
    }
}
