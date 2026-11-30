package com.tock

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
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
 * - Long-press and drag to rearrange icons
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
    val rowSpacing = (36f * scale).coerceAtLeast(18f).dp
    val horizontalPad = (56f * scale).dp
    val dotSize = (12f * scale).coerceAtLeast(7f).dp

    var isReordering by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !isReordering,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = (36f * scale).dp)
        ) { page ->
            val pageApps = pages.getOrElse(page) { emptyList() }
            val pageStartIndex = page * GRID_PAGE_SIZE
            HotAppsPageGrid(
                apps = pageApps,
                pageStartIndex = pageStartIndex,
                iconSize = iconSize,
                cornerRadius = (22f * scale).dp,
                rowSpacing = rowSpacing,
                horizontalPadding = horizontalPad,
                onAppTap = onAppTap,
                onReorderStarted = { isReordering = true },
                onReorderEnded = {
                    isReordering = false
                    onAppsReordered(orderedApps.toList())
                },
                onSwap = { fromGlobal, toGlobal ->
                    if (fromGlobal in orderedApps.indices &&
                        toGlobal in orderedApps.indices &&
                        fromGlobal != toGlobal
                    ) {
                        val item = orderedApps.removeAt(fromGlobal)
                        orderedApps.add(toGlobal, item)
                    }
                }
            )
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
    iconSize: Dp,
    cornerRadius: Dp,
    rowSpacing: Dp,
    horizontalPadding: Dp,
    onAppTap: (BridgeApp) -> Unit,
    onReorderStarted: () -> Unit,
    onReorderEnded: () -> Unit,
    onSwap: (Int, Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current

    var draggingGlobalIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val slotPositions = remember { mutableStateMapOf<Int, Offset>() }
    val iconSizePx = remember { mutableFloatStateOf(0f) }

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
            iconSize = iconSize,
            cornerRadius = cornerRadius,
            draggingGlobalIndex = draggingGlobalIndex,
            dragOffsetX = dragOffsetX,
            dragOffsetY = dragOffsetY,
            onPositioned = { idx, pos, sizePx ->
                slotPositions[idx] = pos
                iconSizePx.floatValue = sizePx
            },
            onDragStart = { idx ->
                draggingGlobalIndex = idx
                dragOffsetX = 0f
                dragOffsetY = 0f
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onReorderStarted()
            },
            onDrag = { idx, dx, dy ->
                dragOffsetX += dx
                dragOffsetY += dy
                val myPos = slotPositions[idx] ?: return@HotAppsRow
                val halfSize = iconSizePx.floatValue / 2f
                val currentCenter = Offset(
                    myPos.x + dragOffsetX + halfSize,
                    myPos.y + dragOffsetY + halfSize
                )
                for ((targetIdx, targetPos) in slotPositions) {
                    if (targetIdx == idx) continue
                    val targetCenter = Offset(targetPos.x + halfSize, targetPos.y + halfSize)
                    if ((currentCenter - targetCenter).getDistance() < halfSize * 0.85f) {
                        val deltaX = myPos.x - targetPos.x
                        val deltaY = myPos.y - targetPos.y
                        onSwap(idx, targetIdx)
                        draggingGlobalIndex = targetIdx
                        dragOffsetX += deltaX
                        dragOffsetY += deltaY
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        break
                    }
                }
            },
            onDragEnd = {
                draggingGlobalIndex = -1
                dragOffsetX = 0f
                dragOffsetY = 0f
                onReorderEnded()
            },
            onAppTap = onAppTap
        )

        if (row2.isNotEmpty()) {
            Spacer(modifier = Modifier.height(rowSpacing))
            HotAppsRow(
                apps = row2,
                rowStartIndex = pageStartIndex + 4,
                iconSize = iconSize,
                cornerRadius = cornerRadius,
                draggingGlobalIndex = draggingGlobalIndex,
                dragOffsetX = dragOffsetX,
                dragOffsetY = dragOffsetY,
                onPositioned = { idx, pos, sizePx ->
                    slotPositions[idx] = pos
                    iconSizePx.floatValue = sizePx
                },
                onDragStart = { idx ->
                    draggingGlobalIndex = idx
                    dragOffsetX = 0f
                    dragOffsetY = 0f
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onReorderStarted()
                },
                onDrag = { idx, dx, dy ->
                    dragOffsetX += dx
                    dragOffsetY += dy
                    val myPos = slotPositions[idx] ?: return@HotAppsRow
                    val halfSize = iconSizePx.floatValue / 2f
                    val currentCenter = Offset(
                        myPos.x + dragOffsetX + halfSize,
                        myPos.y + dragOffsetY + halfSize
                    )
                    for ((targetIdx, targetPos) in slotPositions) {
                        if (targetIdx == idx) continue
                        val targetCenter = Offset(targetPos.x + halfSize, targetPos.y + halfSize)
                        if ((currentCenter - targetCenter).getDistance() < halfSize * 0.85f) {
                            val deltaX = myPos.x - targetPos.x
                            val deltaY = myPos.y - targetPos.y
                            onSwap(idx, targetIdx)
                            draggingGlobalIndex = targetIdx
                            dragOffsetX += deltaX
                            dragOffsetY += deltaY
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            break
                        }
                    }
                },
                onDragEnd = {
                    draggingGlobalIndex = -1
                    dragOffsetX = 0f
                    dragOffsetY = 0f
                    onReorderEnded()
                },
                onAppTap = onAppTap
            )
        }
    }
}

@Composable
private fun HotAppsRow(
    apps: List<BridgeApp>,
    rowStartIndex: Int,
    iconSize: Dp,
    cornerRadius: Dp,
    draggingGlobalIndex: Int,
    dragOffsetX: Float,
    dragOffsetY: Float,
    onPositioned: (Int, Offset, Float) -> Unit,
    onDragStart: (Int) -> Unit,
    onDrag: (Int, Float, Float) -> Unit,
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
                val isDragging = draggingGlobalIndex == globalIndex
                AppIconTile(
                    app = app,
                    globalIndex = globalIndex,
                    iconSize = iconSize,
                    cornerRadius = cornerRadius,
                    isDragging = isDragging,
                    dragOffsetX = if (isDragging) dragOffsetX else 0f,
                    dragOffsetY = if (isDragging) dragOffsetY else 0f,
                    onPositioned = { pos, sizePx -> onPositioned(globalIndex, pos, sizePx) },
                    onDragStart = { onDragStart(globalIndex) },
                    onDrag = { dx, dy -> onDrag(globalIndex, dx, dy) },
                    onDragEnd = onDragEnd,
                    onClick = { onAppTap(app) }
                )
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
    iconSize: Dp,
    cornerRadius: Dp,
    isDragging: Boolean,
    dragOffsetX: Float,
    dragOffsetY: Float,
    onPositioned: (Offset, Float) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = rememberTockPressScale(interactionSource, pressedScale = 0.90f)
    val dragScale by animateFloatAsState(
        targetValue = if (isDragging) 1.15f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dragScale"
    )
    val cachedBitmap = remember(app.id, app.iconBase64) {
        BridgeCache.getCachedIcon(app.id, app.iconBase64)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .zIndex(if (isDragging) 10f else 0f)
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .onGloballyPositioned { coords ->
                onPositioned(coords.positionInRoot(), coords.size.width.toFloat())
            }
            .size(iconSize)
            .graphicsLayer {
                val combined = pressScale.value * dragScale
                scaleX = combined
                scaleY = combined
            }
            .clip(RoundedCornerShape(cornerRadius))
            .pointerInput(globalIndex) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.x, dragAmount.y)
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
