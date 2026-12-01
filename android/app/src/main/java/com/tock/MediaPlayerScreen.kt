package com.tock

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.launch
import kotlin.math.abs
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
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mediaState by TockMediaRepository.state.collectAsStateWithLifecycle()
    val fontFamily = rememberNoDramaFontFamily()

    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatEnabled by remember { mutableStateOf(false) }
    var showVolumeSlider by remember { mutableStateOf(false) }
    var isAdjustingVolume by remember { mutableStateOf(false) }
    var isSpeakerPressed by remember { mutableStateOf(false) }
    var lastVolumeInteractionTick by remember { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val smoothVolume = remember { Animatable(mediaState.volumeFraction) }
    val speakerTouchScale by animateFloatAsState(
        targetValue = if (isSpeakerPressed) 0.86f else 1f,
        animationSpec = TockMotion.MicroPressSpring,
        label = "speakerTouchScale"
    )

    LaunchedEffect(mediaState.volumeFraction, mediaState.isMuted, isAdjustingVolume) {
        if (!isAdjustingVolume) {
            val target = if (mediaState.isMuted) 0f else mediaState.volumeFraction
            smoothVolume.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)
            )
        }
    }

    LaunchedEffect(showVolumeSlider, isAdjustingVolume, lastVolumeInteractionTick) {
        if (showVolumeSlider && !isAdjustingVolume) {
            delay(2400L)
            showVolumeSlider = false
        }
    }

    // Register broadcast receiver & refresh volume/output device on launch and resume
    LaunchedEffect(context) {
        TockMediaRepository.ensureRegistered(context)
    }
    DisposableEffect(lifecycleOwner, context) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                TockMediaRepository.ensureRegistered(context)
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
            .pointerInput(showVolumeSlider) {
                detectTapGestures(
                    onTap = { if (showVolumeSlider) showVolumeSlider = false },
                    onDoubleTap = { onDismiss() }
                )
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
        val speakerIconSize = (28f * scale).dp
        val speakerTouchSize = (40f * scale).dp
        val sliderTrackHeight = (146f * scale).dp
        val sliderTouchWidth = (46f * scale).dp
        val sliderTrackHeightPx = with(density) { sliderTrackHeight.toPx() }.coerceAtLeast(1f)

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
                    // Now Playing pill (tapping opens Spotify / refreshes state)
                    val isSpotify = mediaState.isSpotifySource
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((10f * scale).dp),
                        modifier = Modifier
                            .height((32f * scale).dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(TockColors.LightSurface)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                TockMediaRepository.openSpotifyOrOutput(context)
                            }
                            .padding(horizontal = (14f * scale).dp)
                    ) {
                        SpotifyBadgeIcon(
                            size = (16f * scale).dp,
                            isSpotify = isSpotify
                        )
                        Text(
                            text = "Now Playing",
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
                        text = if (!mediaState.hasTrackMetadata) {
                            "Enable 'Device Broadcast Status' in Spotify"
                        } else if (mediaState.artist.isNotEmpty()) {
                            mediaState.artist
                        } else {
                            "Now Playing"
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
                                            TockMediaRepository.seekToLocalEstimate((frac * durationMs).toLong())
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
                                                TockMediaRepository.seekToLocalEstimate((scrubFraction * durationMs).toLong())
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

                    // Rightmost: Speaker icon
                    // - Tap: toggles Mute / Unmute smoothly
                    // - Hold / Press-and-drag: opens vertical volume slider & adjusts volume smoothly
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(speakerTouchSize)
                            .graphicsLayer {
                                scaleX = speakerTouchScale
                                scaleY = speakerTouchScale
                            }
                            .pointerInput(sliderTrackHeightPx) {
                                val touchSlop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    isSpeakerPressed = true

                                    val startVolume = smoothVolume.value
                                    var dragStarted = false
                                    val earlyAction = withTimeoutOrNull(210L) {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: event.changes.firstOrNull()
                                            if (change == null || !change.pressed || change.changedToUpIgnoreConsumed()) {
                                                return@withTimeoutOrNull "tap"
                                            }
                                            if (abs(change.position.y - down.position.y) > touchSlop) {
                                                return@withTimeoutOrNull "drag"
                                            }
                                        }
                                    }

                                    if (earlyAction == "tap") {
                                        isSpeakerPressed = false
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        TockMediaRepository.toggleMute(context)
                                        lastVolumeInteractionTick += 1
                                        return@awaitEachGesture
                                    }

                                    // Hold or vertical drag -> reveal vertical slider & slide smoothly
                                    isAdjustingVolume = true
                                    showVolumeSlider = true
                                    lastVolumeInteractionTick += 1
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                        if (change == null || !change.pressed || change.changedToUpIgnoreConsumed()) {
                                            break
                                        }
                                        val totalDy = change.position.y - down.position.y
                                        if (!dragStarted && abs(totalDy) > touchSlop) {
                                            dragStarted = true
                                        }
                                        if (dragStarted || earlyAction == "drag") {
                                            change.consume()
                                            val newFrac = (startVolume - totalDy / sliderTrackHeightPx)
                                                .coerceIn(0f, 1f)
                                            scope.launch { smoothVolume.snapTo(newFrac) }
                                            val stepChanged = TockMediaRepository.setVolumeFraction(context, newFrac)
                                            if (stepChanged) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            lastVolumeInteractionTick += 1
                                        }
                                    }

                                    isSpeakerPressed = false
                                    isAdjustingVolume = false
                                    lastVolumeInteractionTick += 1
                                }
                            }
                            .testTag("media_volume_button")
                    ) {
                        val waveLevel = volumeWaveLevel(
                            volumeFraction = mediaState.volumeFraction,
                            isMuted = mediaState.isMuted
                        )
                        DynamicSpeakerIcon(
                            waveLevel = waveLevel,
                            size = speakerIconSize,
                            tint = TockColors.DarkText
                        )
                    }
                }
            }
        }

        // Minimal vertical volume slider directly above the speaker icon (revealed on press/hold)
        val sliderHorizontalOffsetEnd =
            (outerPadH + (speakerTouchSize - sliderTouchWidth) / 2f).coerceAtLeast(0.dp)
        AnimatedVisibility(
            visible = showVolumeSlider,
            enter = fadeIn(tween(180, easing = TockMotion.AppleEase)) +
                scaleIn(
                    initialScale = 0.86f,
                    transformOrigin = TransformOrigin(0.5f, 1f),
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f)
                ),
            exit = fadeOut(tween(150, easing = TockMotion.AppleEase)) +
                scaleOut(
                    targetScale = 0.88f,
                    transformOrigin = TransformOrigin(0.5f, 1f),
                    animationSpec = tween(150)
                ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = sliderHorizontalOffsetEnd,
                    bottom = outerPadBottom + speakerTouchSize + (8f * scale).dp
                )
        ) {
            VerticalVolumeSlider(
                fractionProvider = { smoothVolume.value },
                isActivelyDragging = isAdjustingVolume,
                trackHeight = sliderTrackHeight,
                touchWidth = sliderTouchWidth,
                scale = scale,
                onScrubStart = { frac ->
                    isAdjustingVolume = true
                    scope.launch { smoothVolume.snapTo(frac) }
                    TockMediaRepository.setVolumeFraction(context, frac)
                    lastVolumeInteractionTick += 1
                },
                onScrubDrag = { frac ->
                    scope.launch { smoothVolume.snapTo(frac) }
                    val stepChanged = TockMediaRepository.setVolumeFraction(context, frac)
                    if (stepChanged) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastVolumeInteractionTick += 1
                },
                onScrubEnd = {
                    isAdjustingVolume = false
                    lastVolumeInteractionTick += 1
                },
                onTapLevel = { frac ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    TockMediaRepository.setVolumeFraction(context, frac)
                    lastVolumeInteractionTick += 1
                }
            )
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
private fun VerticalVolumeSlider(
    fractionProvider: () -> Float,
    isActivelyDragging: Boolean,
    trackHeight: Dp,
    touchWidth: Dp,
    scale: Float,
    onScrubStart: (Float) -> Unit,
    onScrubDrag: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    onTapLevel: (Float) -> Unit
) {
    val thumbScale by animateFloatAsState(
        targetValue = if (isActivelyDragging) 1.18f else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
        label = "volumeThumbScale"
    )
    val vertPad = (10f * scale).dp
    var boxHeightPx by remember { mutableFloatStateOf(1f) }
    var vertPadPx by remember { mutableFloatStateOf(0f) }

    fun yToFraction(yPx: Float): Float {
        val usable = (boxHeightPx - 2f * vertPadPx).coerceAtLeast(1f)
        return (1f - (yPx - vertPadPx) / usable).coerceIn(0f, 1f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(touchWidth)
            .height(trackHeight + vertPad * 2)
            .onSizeChanged { sz ->
                boxHeightPx = sz.height.toFloat().coerceAtLeast(1f)
                vertPadPx = (vertPad.value / (trackHeight.value + vertPad.value * 2f)) * boxHeightPx
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onTapLevel(yToFraction(offset.y))
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> onScrubStart(yToFraction(offset.y)) },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        onScrubDrag(yToFraction(change.position.y))
                    },
                    onDragEnd = onScrubEnd,
                    onDragCancel = onScrubEnd
                )
            }
            .testTag("media_vertical_volume_slider")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padY = vertPad.toPx()
            val topY = padY
            val bottomY = (size.height - padY).coerceAtLeast(topY + 1f)
            val usableH = bottomY - topY
            val cx = size.width / 2f
            val trackW = (5f * scale).dp.toPx()
            val baseThumbR = (7.5f * scale).dp.toPx()
            val thumbR = baseThumbR * thumbScale

            val frac = fractionProvider().coerceIn(0f, 1f)
            val thumbY = bottomY - frac * usableH

            // Inactive upper track (#D8D8DC)
            drawRoundRect(
                color = TockColors.LightGray,
                topLeft = Offset(cx - trackW / 2f, topY),
                size = Size(trackW, usableH),
                cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
            )
            // Active lower fill (#1C1C1E)
            val fillH = (bottomY - thumbY).coerceAtLeast(0f)
            if (fillH > 0.5f) {
                drawRoundRect(
                    color = TockColors.DarkText,
                    topLeft = Offset(cx - trackW / 2f, thumbY),
                    size = Size(trackW, fillH),
                    cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
                )
            }
            // Solid circular thumb
            drawCircle(
                color = TockColors.DarkText,
                radius = thumbR,
                center = Offset(cx, thumbY)
            )
        }
    }
}

@Composable
private fun DynamicSpeakerIcon(
    waveLevel: Int,
    size: Dp,
    tint: Color
) {
    val arc1 by animateFloatAsState(
        targetValue = if (waveLevel >= 1) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "speakerArc1"
    )
    val arc2 by animateFloatAsState(
        targetValue = if (waveLevel >= 2) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 400f),
        label = "speakerArc2"
    )
    val arc3 by animateFloatAsState(
        targetValue = if (waveLevel >= 3) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
        label = "speakerArc3"
    )
    val slashProgress by animateFloatAsState(
        targetValue = if (waveLevel == 0) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
        label = "speakerMuteSlash"
    )

    val levelBounce = remember { Animatable(1f) }
    LaunchedEffect(waveLevel) {
        levelBounce.snapTo(if (waveLevel == 0) 0.90f else 1.09f)
        levelBounce.animateTo(
            1f,
            spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
        )
    }

    Canvas(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                val b = levelBounce.value
                scaleX = b
                scaleY = b
            }
            .testTag("media_speaker_icon_level_$waveLevel")
    ) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.075f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Speaker cone anchored left so all 3 wave arcs fit with crisp spacing
        val speaker = Path().apply {
            moveTo(w * 0.08f, h * 0.40f)
            lineTo(w * 0.24f, h * 0.40f)
            lineTo(w * 0.43f, h * 0.23f)
            lineTo(w * 0.43f, h * 0.77f)
            lineTo(w * 0.24f, h * 0.60f)
            lineTo(w * 0.08f, h * 0.60f)
            close()
        }
        drawPath(
            path = speaker,
            color = tint.copy(alpha = if (waveLevel == 0) 0.72f else 1f),
            style = stroke
        )

        // Sound waves 1, 2, 3 with smooth alpha + scale micro-interaction
        fun drawWave(progress: Float, startX: Float, peakX: Float, halfHeightFrac: Float) {
            if (progress <= 0.01f) return
            val clamped = progress.coerceIn(0f, 1f)
            val scaleFactor = 0.78f + 0.22f * clamped
            val hh = halfHeightFrac * scaleFactor
            val xOffset = (1f - clamped) * -0.04f
            val arcPath = Path().apply {
                moveTo(w * (startX + xOffset), h * (0.50f - hh))
                quadraticTo(w * (peakX + xOffset), h * 0.50f, w * (startX + xOffset), h * (0.50f + hh))
            }
            drawPath(
                path = arcPath,
                color = tint.copy(alpha = clamped),
                style = stroke
            )
        }

        drawWave(progress = arc1, startX = 0.53f, peakX = 0.61f, halfHeightFrac = 0.13f)
        drawWave(progress = arc2, startX = 0.65f, peakX = 0.77f, halfHeightFrac = 0.22f)
        drawWave(progress = arc3, startX = 0.78f, peakX = 0.93f, halfHeightFrac = 0.31f)

        // Diagonal cross / mute slash over speaker when muted or volume == 0
        if (slashProgress > 0.01f) {
            val sp = slashProgress.coerceIn(0f, 1f)
            val x0 = w * 0.12f
            val y0 = h * 0.18f
            val x1 = x0 + (w * 0.72f - x0) * sp
            val y1 = y0 + (h * 0.82f - y0) * sp
            // White halo cutout for sharp visual legibility across the speaker cone
            drawLine(
                color = TockColors.White,
                start = Offset(x0, y0),
                end = Offset(x1, y1),
                strokeWidth = sw * 1.95f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(x0, y0),
                end = Offset(x1, y1),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
        }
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
