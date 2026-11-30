package com.tock

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
 * - #FEFEFE clean background, full-bleed (no border/frame)
 * - Centered 4x2 grid of squircle app icons with cached bitmaps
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF2F2F7)) // system grey background
            .systemBarsPadding()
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
    onAppTap: (BridgeApp) -> Unit,
    onAppsReordered: (List<BridgeApp>) -> Unit,
    onUnpair: () -> Unit
) {
    // Local mutable copy for drag reordering
    val orderedApps = remember { mutableStateListOf<BridgeApp>() }
    LaunchedEffect(apps) {
        if (orderedApps.map { it.id } != apps.map { it.id }) {
            orderedApps.clear()
            orderedApps.addAll(apps)
        }
    }

    val pages = remember(orderedApps.toList()) { orderedApps.chunked(GRID_PAGE_SIZE) }
    val pagerState = rememberPagerState { pages.size.coerceAtLeast(1) }
    val dotSize = 8.dp

    var isReordering by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 24.dp),
            pageSpacing = 16.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 36.dp),
            userScrollEnabled = !isReordering
        ) { page ->
            val pageApps = pages.getOrElse(page) { emptyList() }
            val pageStartIndex = page * GRID_PAGE_SIZE
            HotAppsPageGrid(
                apps = pageApps,
                allApps = orderedApps,
                pageStartIndex = pageStartIndex,
                onAppTap = onAppTap,
                onReorderStarted = { isReordering = true },
                onReorderEnded = {
                    isReordering = false
                    onAppsReordered(orderedApps.toList())
                },
                onSwap = { fromGlobal, toGlobal ->
                    if (fromGlobal in orderedApps.indices && toGlobal in orderedApps.indices
                        && fromGlobal != toGlobal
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
                .padding(bottom = 16.dp)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = onUnpair
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(dotCount) { idx ->
                val selected = idx == pagerState.currentPage
                val dotColor by animateColorAsState(
                    targetValue = if (selected) Color(0xFF6C6C70) else Color(0xFFEBEBF0),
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
    allApps: MutableList<BridgeApp>,
    pageStartIndex: Int,
    onAppTap: (BridgeApp) -> Unit,
    onReorderStarted: () -> Unit,
    onReorderEnded: () -> Unit,
    onSwap: (Int, Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    // Track which global index is being dragged, -1 = none
    var draggingGlobalIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    // Track slot positions for hit-testing during drag
    val slotPositions = remember { mutableMapOf<Int, Offset>() }
    val iconSizePx = remember { mutableFloatStateOf(0f) }

    val row1 = apps.take(4)
    val row2 = apps.drop(4).take(4)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Row 1
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (col in 0 until 4) {
                val app = row1.getOrNull(col)
                val globalIndex = pageStartIndex + col
                if (app != null) {
                    DraggableAppIconTile(
                        app = app,
                        globalIndex = globalIndex,
                        isDragging = draggingGlobalIndex == globalIndex,
                        dragOffsetX = if (draggingGlobalIndex == globalIndex) dragOffsetX else 0f,
                        dragOffsetY = if (draggingGlobalIndex == globalIndex) dragOffsetY else 0f,
                        onPositioned = { pos, sizePx ->
                            slotPositions[globalIndex] = pos
                            iconSizePx.floatValue = sizePx
                        },
                        onDragStart = {
                            draggingGlobalIndex = globalIndex
                            dragOffsetX = 0f
                            dragOffsetY = 0f
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onReorderStarted()
                        },
                        onDrag = { dx, dy ->
                            dragOffsetX += dx
                            dragOffsetY += dy
                            // Find target slot
                            val myPos = slotPositions[globalIndex] ?: return@DraggableAppIconTile
                            val currentCenter = Offset(
                                myPos.x + dragOffsetX + iconSizePx.floatValue / 2f,
                                myPos.y + dragOffsetY + iconSizePx.floatValue / 2f
                            )
                            val halfSize = iconSizePx.floatValue / 2f
                            for ((idx, pos) in slotPositions) {
                                if (idx == globalIndex) continue
                                val slotCenter = Offset(
                                    pos.x + halfSize,
                                    pos.y + halfSize
                                )
                                val dist = (currentCenter - slotCenter).getDistance()
                                if (dist < halfSize * 0.8f) {
                                    onSwap(draggingGlobalIndex, idx)
                                    draggingGlobalIndex = idx
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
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
                        onTap = { onAppTap(app) }
                    )
                } else {
                    Spacer(modifier = Modifier.size(80.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Row 2
        if (row2.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (col in 0 until 4) {
                    val app = row2.getOrNull(col)
                    val globalIndex = pageStartIndex + 4 + col
                    if (app != null) {
                        DraggableAppIconTile(
                            app = app,
                            globalIndex = globalIndex,
                            isDragging = draggingGlobalIndex == globalIndex,
                            dragOffsetX = if (draggingGlobalIndex == globalIndex) dragOffsetX else 0f,
                            dragOffsetY = if (draggingGlobalIndex == globalIndex) dragOffsetY else 0f,
                            onPositioned = { pos, sizePx ->
                                slotPositions[globalIndex] = pos
                                iconSizePx.floatValue = sizePx
                            },
                            onDragStart = {
                                draggingGlobalIndex = globalIndex
                                dragOffsetX = 0f
                                dragOffsetY = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onReorderStarted()
                            },
                            onDrag = { dx, dy ->
                                dragOffsetX += dx
                                dragOffsetY += dy
                                val myPos = slotPositions[globalIndex] ?: return@DraggableAppIconTile
                                val currentCenter = Offset(
                                    myPos.x + dragOffsetX + iconSizePx.floatValue / 2f,
                                    myPos.y + dragOffsetY + iconSizePx.floatValue / 2f
                                )
                                val halfSize = iconSizePx.floatValue / 2f
                                for ((idx, pos) in slotPositions) {
                                    if (idx == globalIndex) continue
                                    val slotCenter = Offset(pos.x + halfSize, pos.y + halfSize)
                                    val dist = (currentCenter - slotCenter).getDistance()
                                    if (dist < halfSize * 0.8f) {
                                        onSwap(draggingGlobalIndex, idx)
                                        draggingGlobalIndex = idx
                                        dragOffsetX = 0f
                                        dragOffsetY = 0f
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
                            onTap = { onAppTap(app) }
                        )
                    } else {
                        Spacer(modifier = Modifier.size(80.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DraggableAppIconTile(
    app: BridgeApp,
    globalIndex: Int,
    isDragging: Boolean,
    dragOffsetX: Float,
    dragOffsetY: Float,
    onPositioned: (Offset, Float) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onTap: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val iconSize = 76.dp
    val cornerRadius = 18.dp

    val animScale by animateFloatAsState(
        targetValue = if (isDragging) 1.15f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dragScale"
    )
    val elevation by animateDpAsState(
        targetValue = if (isDragging) 12.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dragElevation"
    )

    val cachedBitmap = remember(app.id, app.iconBase64) {
        BridgeCache.getCachedIcon(app.id, app.iconBase64)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .zIndex(if (isDragging) 10f else 0f)
            .offset {
                IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt())
            }
            .onGloballyPositioned { coords ->
                val pos = coords.positionInParent()
                onPositioned(pos, coords.size.width.toFloat())
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    scaleX = animScale
                    scaleY = animScale
                }
                .shadow(elevation, RoundedCornerShape(cornerRadius))
                .clip(RoundedCornerShape(cornerRadius))
                .background(Color.White)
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
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTap()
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
                        .background(Color(0xFFEBEBF0))
                ) {
                    Text(
                        text = app.name.take(2).uppercase(),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        color = TockColors.DarkText
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // App name label below icon
        Text(
            text = app.name,
            fontSize = 11.sp,
            color = Color(0xFF3C3C43),
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(iconSize)
        )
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
