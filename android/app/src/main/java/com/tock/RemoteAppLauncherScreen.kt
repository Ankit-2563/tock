package com.tock

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

private const val GRID_PAGE_SIZE = 8 // 4 x 2 per page matching Figma No Drama Hot Apps

/**
 * "No Drama Hot Apps" screen matching the 874x402 Figma layout:
 * - #FEFEFE clean background
 * - Centered 4x2 grid of squircle app icons with cached bitmaps (no frames, no labels)
 * - Centered pagination dots at bottom (#6C6C70 active, #EBEBF0 inactive)
 * - Long-press and drag to rearrange icons (including across pages via edge dwell)
 * - Automatic WiFi discovery & reconnection after first pair
 * - Mobile-generated 6-digit pairing code entered on the laptop app
 */
@Composable
fun RemoteAppLauncherScreen(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by BridgeStateHolder.state.collectAsStateWithLifecycle()

    var dragY by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(TockColors.White)
            .systemBarsPadding()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onDismiss() })
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragY = 0f },
                    onVerticalDrag = { _, delta ->
                        dragY += delta
                        if (dragY > 110f) onDismiss()
                    }
                )
            }
            .testTag("hot_apps_screen")
    ) {
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)

        AnimatedContent(
            targetState = state,
            transitionSpec = {
                fadeIn(tween(TockMotion.SCREEN_ENTER_MS, easing = TockMotion.AppleEase)) togetherWith
                    fadeOut(tween(TockMotion.SCREEN_EXIT_MS, easing = TockMotion.AppleEase))
            },
            label = "bridgeState"
        ) { s ->
            when (s) {
                is BridgeState.Discovering -> {
                    CenteredStatus("Finding your computer on WiFi...", showSpinner = true)
                }

                is BridgeState.ShowingPairingCode -> {
                    PairingCodePanel(
                        pin = s.pin,
                        hostname = s.hostname,
                        ip = s.ip,
                        onRetryDiscover = {
                            scope.launch { startAutoPairFlow(context) }
                        },
                        onManualIp = { manualIp ->
                            scope.launch { pairWithManualIp(context, manualIp, s.pin) }
                        }
                    )
                }

                is BridgeState.LoadingApps -> {
                    CenteredStatus("Loading Hot Apps...", showSpinner = true)
                }

                is BridgeState.Ready -> {
                    HotAppsPager(
                        apps = s.apps,
                        scale = scale,
                        onAppTap = { app ->
                            scope.launch {
                                val res = BridgeClient.launchApp(context, app.id)
                                if (res.isFailure) {
                                    reloadApps(context)
                                }
                            }
                        },
                        onAppsReordered = { reordered ->
                            scope.launch {
                                BridgeCache.saveApps(context, reordered)
                                BridgeStateHolder.update(
                                    BridgeState.Ready(s.ip, s.port, reordered, s.deviceName)
                                )
                            }
                        },
                        onUnpair = {
                            BridgeCrypto.clearSession(context)
                            BridgeCache.clear(context)
                            scope.launch { startAutoPairFlow(context) }
                        }
                    )
                }

                is BridgeState.Error -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = s.message,
                            color = TockColors.Gray,
                            textAlign = TextAlign.Center,
                            fontSize = 15.sp
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { scope.launch { startAutoPairFlow(context) } },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = TockColors.SystemYellow)
                        ) {
                            Text("Retry", color = TockColors.DarkText)
                        }
                    }
                }
            }
        }
    }

    // Auto-restore cached apps + reconnect silently on same WiFi, or start mobile-code pairing
    LaunchedEffect(Unit) {
        if (BridgeCrypto.isPaired(context)) {
            val cached = BridgeCache.loadApps(context)
            val ip = BridgeCrypto.loadBridgeIp(context) ?: ""
            val port = BridgeCrypto.loadBridgePort(context)
            val name = BridgeCrypto.loadDeviceName(context)
            if (cached.isNotEmpty()) {
                BridgeStateHolder.update(BridgeState.Ready(ip, port, cached, name))
            }
            reloadApps(context)
        } else {
            startAutoPairFlow(context)
        }
    }

    // Live-detect when desktop clicks "Unpair Device" while Hot Apps is open
    LaunchedEffect(state is BridgeState.Ready) {
        if (state is BridgeState.Ready) {
            while (true) {
                delay(3000L)
                if (!BridgeClient.isDesktopStillPaired(context)) {
                    startAutoPairFlow(context)
                    break
                }
            }
        }
    }
}

@Composable
private fun PairingCodePanel(
    pin: String,
    hostname: String,
    ip: String?,
    onRetryDiscover: () -> Unit,
    onManualIp: (String) -> Unit
) {
    val fontFamily = rememberNoDramaFontFamily()
    var showManual by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (hostname.isNotEmpty()) "Pair with $hostname" else "Pair with Computer",
            fontFamily = fontFamily,
            fontSize = 16.sp,
            color = TockColors.Gray
        )
        Spacer(Modifier.height(10.dp))

        Text(
            text = "${pin.take(3)} ${pin.drop(3)}",
            fontFamily = fontFamily,
            fontSize = 56.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 4.sp,
            color = TockColors.DarkText,
            modifier = Modifier.testTag("pairing_code_text")
        )

        Spacer(Modifier.height(10.dp))
        Text(
            text = if (ip != null) {
                "Open Tock Bridge on your Mac, Windows, or Linux laptop → Enter Pairing Code"
            } else {
                "Open Tock Bridge on your computer on the same WiFi, then tap Scan"
            },
            fontSize = 13.sp,
            color = TockColors.Gray,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ip == null) {
                Button(
                    onClick = onRetryDiscover,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = TockColors.SystemYellow)
                ) {
                    Text("Scan WiFi", color = TockColors.DarkText)
                }
            }
            TextButton(onClick = { showManual = !showManual }) {
                Text("Enter IP", color = TockColors.Gray)
            }
        }

        if (showManual) {
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("Laptop IP") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(200.dp)
                )
                Button(
                    onClick = { if (manualIp.isNotBlank()) onManualIp(manualIp.trim()) },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = TockColors.SystemYellow)
                ) {
                    Text("Connect", color = TockColors.DarkText)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HotAppsPager(
    apps: List<BridgeApp>,
    scale: Float,
    onAppTap: (BridgeApp) -> Unit,
    onAppsReordered: (List<BridgeApp>) -> Unit,
    onUnpair: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val orderedApps = remember { mutableStateListOf<BridgeApp>() }
    LaunchedEffect(apps) {
        if (orderedApps.map { it.id } != apps.map { it.id }) {
            orderedApps.clear()
            orderedApps.addAll(apps)
        }
    }

    val pages = remember(orderedApps.toList()) { orderedApps.chunked(GRID_PAGE_SIZE) }
    val pagerState = rememberPagerState { pages.size.coerceAtLeast(1) }
    val iconSize = (104f * scale).coerceAtLeast(64f).dp
    val cornerRadius = (22f * scale).dp
    val rowSpacing = (36f * scale).coerceAtLeast(18f).dp
    val horizontalPad = (56f * scale).dp
    val dotSize = (12f * scale).coerceAtLeast(7f).dp

    // Cross-page drag state tracked by app.id
    var draggingApp by remember { mutableStateOf<BridgeApp?>(null) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var grabOffsetFromCenter by remember { mutableStateOf(Offset.Zero) }
    var containerRootOrigin by remember { mutableStateOf(Offset.Zero) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }

    // Slot rects in root coordinates for the active page
    val slotRects = remember { mutableStateMapOf<Int, Rect>() }

    // Edge-dwell direction: -1 = previous page, +1 = next page, 0 = none
    val edgeThresholdPx = with(density) { 52.dp.toPx() }
    val edgeDirection = remember(draggingApp, dragPointerRoot, containerWidthPx, pagerState.currentPage, pages.size) {
        if (draggingApp == null || containerWidthPx <= 0f) {
            0
        } else {
            val localX = dragPointerRoot.x - containerRootOrigin.x
            when {
                localX < edgeThresholdPx && pagerState.currentPage > 0 -> -1
                localX > containerWidthPx - edgeThresholdPx && pagerState.currentPage < pages.lastIndex -> 1
                else -> 0
            }
        }
    }

    // Auto-flip page when holding dragged icon near left/right edge
    LaunchedEffect(edgeDirection, draggingApp?.id) {
        val active = draggingApp ?: return@LaunchedEffect
        if (edgeDirection == 0) return@LaunchedEffect

        delay(420L)
        val targetPage = (pagerState.currentPage + edgeDirection).coerceIn(0, pages.lastIndex)
        if (targetPage != pagerState.currentPage) {
            val fromIdx = orderedApps.indexOfFirst { it.id == active.id }
            if (fromIdx != -1) {
                val targetSlot = if (edgeDirection > 0) {
                    (targetPage * GRID_PAGE_SIZE).coerceAtMost(orderedApps.lastIndex)
                } else {
                    ((targetPage + 1) * GRID_PAGE_SIZE - 1).coerceAtMost(orderedApps.lastIndex)
                }
                if (fromIdx != targetSlot) {
                    val item = orderedApps.removeAt(fromIdx)
                    orderedApps.add(targetSlot, item)
                }
            }
            slotRects.clear()
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            pagerState.animateScrollToPage(
                targetPage,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    // Hit-test pointer against slots on the current page
    fun maybeSwapWithHoveredSlot(pointerRoot: Offset) {
        val active = draggingApp ?: return
        val currentIdx = orderedApps.indexOfFirst { it.id == active.id }
        if (currentIdx == -1) return

        val pageStart = pagerState.currentPage * GRID_PAGE_SIZE
        val pageEnd = (pageStart + GRID_PAGE_SIZE).coerceAtMost(orderedApps.size)

        for (slotIdx in pageStart until pageEnd) {
            if (slotIdx == currentIdx) continue
            val rect = slotRects[slotIdx] ?: continue
            // Shrink hit box slightly to prevent jittery back-and-forth swaps at boundaries
            val inset = rect.width * 0.12f
            val hitRect = Rect(
                rect.left + inset,
                rect.top + inset,
                rect.right - inset,
                rect.bottom - inset
            )
            if (hitRect.contains(pointerRoot)) {
                val item = orderedApps.removeAt(currentIdx)
                orderedApps.add(slotIdx, item)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                break
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerRootOrigin = coords.positionInRoot()
                containerWidthPx = coords.size.width.toFloat()
            }
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = draggingApp == null,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = (36f * scale).dp)
        ) { page ->
            val pageApps = pages.getOrElse(page) { emptyList() }
            val pageStartIndex = page * GRID_PAGE_SIZE
            HotAppsPageGrid(
                apps = pageApps,
                pageStartIndex = pageStartIndex,
                draggingAppId = draggingApp?.id,
                iconSize = iconSize,
                cornerRadius = cornerRadius,
                rowSpacing = rowSpacing,
                horizontalPadding = horizontalPad,
                onSlotRect = { globalIdx, rect ->
                    if (page == pagerState.currentPage) {
                        slotRects[globalIdx] = rect
                    }
                },
                onDragStart = { app, pointerRoot, centerOffset ->
                    draggingApp = app
                    dragPointerRoot = pointerRoot
                    grabOffsetFromCenter = centerOffset
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onDrag = { delta ->
                    dragPointerRoot += delta
                    maybeSwapWithHoveredSlot(dragPointerRoot)
                },
                onDragEnd = {
                    if (draggingApp != null) {
                        draggingApp = null
                        onAppsReordered(orderedApps.toList())
                    }
                },
                onAppTap = onAppTap
            )
        }

        // Floating dragged icon overlay (renders above pager so it crosses pages seamlessly)
        draggingApp?.let { active ->
            val iconSizePx = with(density) { iconSize.toPx() }
            val dragScale by animateFloatAsState(
                targetValue = 1.16f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
                label = "floatingDragScale"
            )
            val topLeftInContainer = Offset(
                x = (dragPointerRoot.x - containerRootOrigin.x) - grabOffsetFromCenter.x - iconSizePx / 2f,
                y = (dragPointerRoot.y - containerRootOrigin.y) - grabOffsetFromCenter.y - iconSizePx / 2f
            )
            val cachedBitmap = remember(active.id, active.iconBase64) {
                BridgeCache.getCachedIcon(active.id, active.iconBase64)
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .zIndex(50f)
                    .offset {
                        IntOffset(
                            topLeftInContainer.x.roundToInt(),
                            topLeftInContainer.y.roundToInt()
                        )
                    }
                    .size(iconSize)
                    .graphicsLayer {
                        scaleX = dragScale
                        scaleY = dragScale
                    }
                    .drawBehind {
                        val shadowColor = Color.Black.copy(alpha = 0.04f).toArgb()
                        val offsetPx = 8.dp.toPx()
                        val blurPx = 12.dp.toPx()
                        val cornerPx = cornerRadius.toPx()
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
                                left = offsetPx,
                                top = offsetPx,
                                right = size.width + offsetPx,
                                bottom = size.height + offsetPx,
                                radiusX = cornerPx,
                                radiusY = cornerPx,
                                paint = paint
                            )
                        }
                    }
                    .clip(RoundedCornerShape(cornerRadius))
            ) {
                AppIconBitmap(app = active, cachedBitmap = cachedBitmap)
            }
        }

        // Bottom pagination dots (#6C6C70 active, #EBEBF0 inactive) matching Figma
        val dotCount = pages.size.coerceAtLeast(1)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = (20f * scale).dp)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = onUnpair
                ),
            horizontalArrangement = Arrangement.spacedBy((16f * scale).dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(dotCount) { idx ->
                val selected = idx == pagerState.currentPage
                val dotColor by animateColorAsState(
                    targetValue = if (selected) Color(0xFF6C6C70) else TockColors.LightSurface,
                    animationSpec = tween(240, easing = TockMotion.AppleEase),
                    label = "hotAppsDotColor"
                )
                Box(
                    modifier = Modifier
                        .size(dotSize)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}

@Composable
private fun HotAppsPageGrid(
    apps: List<BridgeApp>,
    pageStartIndex: Int,
    draggingAppId: String?,
    iconSize: Dp,
    cornerRadius: Dp,
    rowSpacing: Dp,
    horizontalPadding: Dp,
    onSlotRect: (Int, Rect) -> Unit,
    onDragStart: (BridgeApp, Offset, Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onAppTap: (BridgeApp) -> Unit
) {
    val lastPositions = remember { mutableStateMapOf<String, Offset>() }

    val row1 = apps.take(4)
    val row2 = apps.drop(4).take(4)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HotAppsRow(
            apps = row1,
            rowStartIndex = pageStartIndex,
            draggingAppId = draggingAppId,
            iconSize = iconSize,
            cornerRadius = cornerRadius,
            lastPositions = lastPositions,
            onSlotRect = onSlotRect,
            onDragStart = onDragStart,
            onDrag = onDrag,
            onDragEnd = onDragEnd,
            onAppTap = onAppTap
        )

        if (row2.isNotEmpty()) {
            Spacer(modifier = Modifier.height(rowSpacing))
            HotAppsRow(
                apps = row2,
                rowStartIndex = pageStartIndex + 4,
                draggingAppId = draggingAppId,
                iconSize = iconSize,
                cornerRadius = cornerRadius,
                lastPositions = lastPositions,
                onSlotRect = onSlotRect,
                onDragStart = onDragStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onAppTap = onAppTap
            )
        }
    }
}

@Composable
private fun HotAppsRow(
    apps: List<BridgeApp>,
    rowStartIndex: Int,
    draggingAppId: String?,
    iconSize: Dp,
    cornerRadius: Dp,
    lastPositions: MutableMap<String, Offset>,
    onSlotRect: (Int, Rect) -> Unit,
    onDragStart: (BridgeApp, Offset, Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onAppTap: (BridgeApp) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (col in 0 until 4) {
            val app = apps.getOrNull(col)
            val globalIndex = rowStartIndex + col
            if (app != null) {
                key(app.id) {
                    AppIconTile(
                        app = app,
                        globalIndex = globalIndex,
                        isHiddenForDrag = draggingAppId == app.id,
                        iconSize = iconSize,
                        cornerRadius = cornerRadius,
                        lastPositions = lastPositions,
                        onSlotRect = { rect -> onSlotRect(globalIndex, rect) },
                        onDragStart = { pointerRoot, grabCenterOffset ->
                            onDragStart(app, pointerRoot, grabCenterOffset)
                        },
                        onDrag = onDrag,
                        onDragEnd = onDragEnd,
                        onClick = { onAppTap(app) }
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(iconSize))
            }
        }
    }
}

@Composable
private fun AppIconTile(
    app: BridgeApp,
    globalIndex: Int,
    isHiddenForDrag: Boolean,
    iconSize: Dp,
    cornerRadius: Dp,
    lastPositions: MutableMap<String, Offset>,
    onSlotRect: (Rect) -> Unit,
    onDragStart: (Offset, Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = rememberTockPressScale(interactionSource, pressedScale = 0.90f)
    val cachedBitmap = remember(app.id, app.iconBase64) {
        BridgeCache.getCachedIcon(app.id, app.iconBase64)
    }

    // Smooth spring glide whenever this app moves to a new slot
    val glideOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var tileRootPos by remember { mutableStateOf(Offset.Zero) }
    var tileSizePx by remember { mutableFloatStateOf(0f) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .onGloballyPositioned { coords ->
                val newPos = coords.positionInRoot()
                val sizeF = coords.size.width.toFloat()
                tileRootPos = newPos
                tileSizePx = sizeF
                onSlotRect(Rect(newPos.x, newPos.y, newPos.x + sizeF, newPos.y + coords.size.height.toFloat()))

                val prev = lastPositions[app.id]
                lastPositions[app.id] = newPos
                if (prev != null && prev != newPos && !isHiddenForDrag) {
                    val delta = prev - newPos
                    if (delta.getDistance() > 2f) {
                        scope.launch {
                            glideOffset.snapTo(delta)
                            glideOffset.animateTo(
                                Offset.Zero,
                                spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                }
            }
            .offset {
                IntOffset(glideOffset.value.x.roundToInt(), glideOffset.value.y.roundToInt())
            }
            .alpha(if (isHiddenForDrag) 0f else 1f)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .clip(RoundedCornerShape(cornerRadius))
            .pointerInput(app.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { localOffset ->
                        val pointerRoot = tileRootPos + localOffset
                        val center = Offset(tileSizePx / 2f, tileSizePx / 2f)
                        onDragStart(pointerRoot, localOffset - center)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .testTag("hot_app_${app.id}")
    ) {
        AppIconBitmap(app = app, cachedBitmap = cachedBitmap)
    }
}

@Composable
private fun AppIconBitmap(
    app: BridgeApp,
    cachedBitmap: androidx.compose.ui.graphics.ImageBitmap?
) {
    if (cachedBitmap != null) {
        Image(
            bitmap = cachedBitmap,
            contentDescription = app.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(TockColors.LightSurface)
        ) {
            Text(
                text = app.name.take(2).uppercase(),
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                color = TockColors.DarkText
            )
        }
    }
}

@Composable
private fun CenteredStatus(message: String, showSpinner: Boolean = false) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (showSpinner) {
            CircularProgressIndicator(color = TockColors.SystemYellow, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(14.dp))
        }
        Text(message, color = TockColors.Gray, fontSize = 15.sp)
    }
}

// ── Pairing & Refresh Flows ───────────────────────────────────────────────────

private fun generateSixDigitPin(): String =
    Random.nextInt(100_000, 1_000_000).toString()

private suspend fun startAutoPairFlow(ctx: Context) {
    BridgeStateHolder.update(BridgeState.Discovering)
    val found = BridgeDiscovery.discover()
    val pin = generateSixDigitPin()

    if (found.isEmpty()) {
        BridgeStateHolder.update(
            BridgeState.ShowingPairingCode(pin = pin, ip = null, port = 7439, hostname = "")
        )
        return
    }

    val bridge = found.first()
    pairWithEndpoint(ctx, bridge.ip, bridge.port, bridge.hostname, pin)
}

private suspend fun pairWithManualIp(ctx: Context, ip: String, pin: String) {
    val ping = BridgeClient.ping(ip, 7439)
    if (ping.isFailure) {
        BridgeStateHolder.update(
            BridgeState.Error("Cannot reach $ip:7439.\nMake sure Tock Bridge is running on the same WiFi.")
        )
        return
    }
    pairWithEndpoint(ctx, ip, 7439, ping.getOrNull()?.hostname ?: ip, pin)
}

private suspend fun pairWithEndpoint(
    ctx: Context,
    ip: String,
    port: Int,
    hostname: String,
    pin: String
) {
    val initRes = BridgeClient.pairInit(ip, port, pin)
    if (initRes.isFailure) {
        BridgeStateHolder.update(
            BridgeState.Error("Failed to start pairing with $hostname.")
        )
        return
    }

    BridgeStateHolder.update(
        BridgeState.ShowingPairingCode(pin = pin, ip = ip, port = port, hostname = hostname)
    )

    // Poll until user enters the 6-digit code in the laptop app (up to 3 minutes)
    repeat(180) {
        val current = BridgeStateHolder.state.value
        if (current !is BridgeState.ShowingPairingCode || current.pin != pin) return

        val status = BridgeClient.pollPairStatus(ip, port, pin).getOrNull()
        if (status != null && status.paired && status.sessionKeyHex.isNotEmpty()) {
            BridgeCrypto.saveSession(ctx, status.sessionKeyHex, ip, port, hostname, status.fingerprint)
            reloadApps(ctx)
            return
        }
        delay(1000L)
    }
}

private suspend fun reloadApps(ctx: Context) {
    val result = BridgeClient.fetchApps(ctx)
    if (result.isSuccess) {
        val apps = result.getOrThrow()
        val ip = BridgeCrypto.loadBridgeIp(ctx) ?: ""
        val port = BridgeCrypto.loadBridgePort(ctx)
        val name = BridgeCrypto.loadDeviceName(ctx)
        BridgeStateHolder.update(BridgeState.Ready(ip, port, apps, name))
    } else if (!BridgeCrypto.isPaired(ctx)) {
        startAutoPairFlow(ctx)
    } else if (BridgeStateHolder.state.value !is BridgeState.Ready) {
        BridgeStateHolder.update(
            BridgeState.Error(
                result.exceptionOrNull()?.message ?: "Computer unreachable on WiFi."
            )
        )
    }
}
