package com.tock

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

/** Format bytes/sec neatly into B/s, KB/s, or MB/s. */
fun formatByteRate(bytesPerSec: Double): String {
    val safe = bytesPerSec.coerceAtLeast(0.0)
    return when {
        safe < 1024.0 -> "${safe.roundToInt()} B/s"
        safe < 1024.0 * 1024.0 -> String.format("%.0f KB/s", safe / 1024.0)
        safe < 1024.0 * 1024.0 * 1024.0 -> String.format("%.1f MB/s", safe / (1024.0 * 1024.0))
        else -> String.format("%.2f GB/s", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

/** Format uptime seconds concisely (e.g. "2d 4h", "3h 12m", "42m"). */
fun formatUptimeShort(uptimeSec: Long): String {
    val s = uptimeSec.coerceAtLeast(0L)
    val days = s / 86_400L
    val hours = (s % 86_400L) / 3_600L
    val mins = (s % 3_600L) / 60L
    return when {
        days > 0L -> "${days}d ${hours}h"
        hours > 0L -> "${hours}h ${mins}m"
        else -> "${mins}m"
    }
}

sealed interface PcStatsUiState {
    data object NotPaired : PcStatsUiState
    data object Loading : PcStatsUiState
    data class Error(val message: String) : PcStatsUiState
    data class Ready(val snapshot: PcDashboardSnapshot) : PcStatsUiState
}

/**
 * "No Drama PC Stats & Agent Guard" screen opened by swiping right-to-left on the Clock:
 * - Live Windows / macOS / Linux telemetry (CPU, RAM, GPU, Disk, Network, Battery, Uptime)
 * - Live PhoneBox-style AI Agent Permission Cards (Claude Code / Codex / Cursor Allow & Deny)
 */
@Composable
fun PcStatsScreen(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var uiState by remember {
        mutableStateOf<PcStatsUiState>(
            if (BridgeCrypto.isPaired(context)) PcStatsUiState.Loading else PcStatsUiState.NotPaired
        )
    }
    var serverClockOffsetMs by remember { mutableLongStateOf(0L) }
    var lastTopApprovalId by remember { mutableStateOf<String?>(null) }

    suspend fun refreshOnce() {
        if (!BridgeCrypto.isPaired(context)) {
            uiState = PcStatsUiState.NotPaired
            return
        }
        val res = BridgeClient.fetchSystemStats(context)
        if (res.isSuccess) {
            val snap = res.getOrThrow()
            serverClockOffsetMs = snap.serverNowMs - System.currentTimeMillis()
            val topId = snap.approvals.firstOrNull()?.id
            if (topId != null && topId != lastTopApprovalId) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            lastTopApprovalId = topId
            uiState = PcStatsUiState.Ready(snap)
        } else if (!BridgeCrypto.isPaired(context)) {
            uiState = PcStatsUiState.NotPaired
        } else if (uiState !is PcStatsUiState.Ready) {
            uiState = PcStatsUiState.Error(res.exceptionOrNull()?.message ?: "Laptop unreachable on WiFi")
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            refreshOnce()
            delay(1500L)
        }
    }

    PcStatsContent(
        uiState = uiState,
        serverClockOffsetMs = serverClockOffsetMs,
        onDismiss = onDismiss,
        onRetry = {
            uiState = if (BridgeCrypto.isPaired(context)) PcStatsUiState.Loading else PcStatsUiState.NotPaired
            scope.launch { refreshOnce() }
        },
        onToggleAgentRouting = { enabled ->
            scope.launch {
                BridgeClient.configureAgentHooks(context, enabled = enabled)
                refreshOnce()
            }
        },
        onInstallHooks = { install ->
            scope.launch {
                BridgeClient.configureAgentHooks(context, install = install, enabled = true)
                refreshOnce()
            }
        },
        onSendTestApproval = {
            scope.launch {
                BridgeClient.configureAgentHooks(context, enabled = true, sendTest = true)
                refreshOnce()
            }
        },
        onDecideApproval = { card, decision ->
            scope.launch {
                BridgeClient.decideAgentApproval(context, card.id, decision)
                refreshOnce()
            }
        },
        modifier = modifier
    )
}

@Composable
internal fun PcStatsContent(
    uiState: PcStatsUiState,
    serverClockOffsetMs: Long,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onToggleAgentRouting: (Boolean) -> Unit,
    onInstallHooks: (Boolean) -> Unit,
    onSendTestApproval: () -> Unit,
    onDecideApproval: (AgentApprovalCard, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val fontFamily = rememberNoDramaFontFamily()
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
                        if (dragX > 96f) {
                            dragX = 0f
                            onDismiss()
                        }
                    }
                )
            }
            .testTag("pc_stats_screen")
    ) {
        val scale = min(maxWidth.value / 874f, maxHeight.value / 402f).coerceAtLeast(0.45f)
        val padH = (44f * scale).dp
        val padV = (26f * scale).dp

        when (uiState) {
            is PcStatsUiState.NotPaired -> {
                StatsEmptyMessage(
                    title = "Laptop not paired",
                    subtitle = "Swipe up from the clock to pair Tock Bridge on your Windows, Mac, or Linux laptop first.",
                    actionLabel = "Check Again",
                    onAction = onRetry
                )
            }

            is PcStatsUiState.Loading -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = TockColors.SystemYellow,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Connecting to your laptop…",
                        fontFamily = fontFamily,
                        color = TockColors.Gray,
                        fontSize = 15.sp
                    )
                }
            }

            is PcStatsUiState.Error -> {
                StatsEmptyMessage(
                    title = "Laptop unreachable",
                    subtitle = uiState.message,
                    actionLabel = "Retry",
                    onAction = onRetry
                )
            }

            is PcStatsUiState.Ready -> {
                val snap = uiState.snapshot
                val activeApproval = snap.approvals.firstOrNull()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = padH, vertical = padV),
                    verticalArrangement = Arrangement.spacedBy((14f * scale).dp)
                ) {
                    StatsHeaderRow(
                        snap = snap,
                        scale = scale,
                        fontFamily = fontFamily,
                        onToggleAgentRouting = onToggleAgentRouting,
                        onInstallHooks = onInstallHooks,
                        onSendTestApproval = onSendTestApproval
                    )

                    AnimatedContent(
                        targetState = activeApproval,
                        contentKey = { card -> card?.id ?: "metrics" },
                        transitionSpec = {
                            (fadeIn(tween(220, easing = TockMotion.AppleEase)) +
                                scaleIn(initialScale = 0.97f, animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium))) togetherWith
                                (fadeOut(tween(160, easing = TockMotion.AppleEase)) +
                                    scaleOut(targetScale = 0.98f))
                        },
                        label = "pcStatsBody",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { card ->
                        if (card != null) {
                            AgentApprovalFocusCard(
                                card = card,
                                queuedCount = (snap.approvals.size - 1).coerceAtLeast(0),
                                serverClockOffsetMs = serverClockOffsetMs,
                                scale = scale,
                                fontFamily = fontFamily,
                                onDecide = { decision -> onDecideApproval(card, decision) }
                            )
                        } else {
                            MetricsGrid(
                                snap = snap,
                                scale = scale,
                                fontFamily = fontFamily,
                                onInstallHooks = { onInstallHooks(true) },
                                onSendTestApproval = onSendTestApproval
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StatsHeaderRow(
    snap: PcDashboardSnapshot,
    scale: Float,
    fontFamily: FontFamily,
    onToggleAgentRouting: (Boolean) -> Unit,
    onInstallHooks: (Boolean) -> Unit,
    onSendTestApproval: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val st = snap.stats

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Machine + OS + Uptime + Battery
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((8f * scale).dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((8f * scale).dp),
                modifier = Modifier
                    .height((34f * scale).dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(TockColors.LightSurface)
                    .padding(horizontal = (14f * scale).dp)
            ) {
                Box(
                    modifier = Modifier
                        .size((8f * scale).dp)
                        .clip(CircleShape)
                        .background(TockColors.SystemGreen)
                )
                Text(
                    text = "${st.hostname.ifEmpty { "Laptop" }} · ${st.os.ifEmpty { "PC" }} · up ${formatUptimeShort(st.uptimeSec)}",
                    fontFamily = fontFamily,
                    fontSize = (13f * scale).sp,
                    color = TockColors.DarkText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (st.batteryPct != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((5f * scale).dp),
                    modifier = Modifier
                        .height((34f * scale).dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(TockColors.LightSurface)
                        .padding(horizontal = (12f * scale).dp)
                ) {
                    val battColor = when {
                        st.batteryCharging == true -> TockColors.SystemGreen
                        st.batteryPct <= 20 -> TockColors.SystemRed
                        else -> TockColors.DarkText
                    }
                    Box(
                        modifier = Modifier
                            .size((7f * scale).dp)
                            .clip(CircleShape)
                            .background(battColor)
                    )
                    Text(
                        text = "${st.batteryPct}%${if (st.batteryCharging == true) " ⚡" else ""}",
                        fontFamily = fontFamily,
                        fontSize = (13f * scale).sp,
                        color = TockColors.DarkText
                    )
                }
            }
        }

        // Right: AI Agents Guard pill (tap: toggle or install hooks; long-press: test prompt)
        val hooksInstalled = snap.hooks.anyInstalled
        val pendingCount = snap.approvals.size
        val pillBg = when {
            pendingCount > 0 -> TockColors.SystemYellow.copy(alpha = 0.25f)
            !snap.approvalsEnabled -> TockColors.LightSurface
            hooksInstalled -> Color(0xFFE7F7EC)
            else -> TockColors.LightSurface
        }
        val dotColor = when {
            pendingCount > 0 -> TockColors.SystemOrange
            !snap.approvalsEnabled -> TockColors.Gray
            hooksInstalled -> TockColors.SystemGreen
            else -> TockColors.SystemOrange
        }
        val label = when {
            pendingCount > 0 -> "$pendingCount Agent Pending"
            !snap.approvalsEnabled -> "Agents Paused"
            hooksInstalled -> "Agent Guard Active"
            else -> "Enable Agent Hooks"
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((8f * scale).dp),
            modifier = Modifier
                .height((34f * scale).dp)
                .clip(RoundedCornerShape(100.dp))
                .background(pillBg)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (!hooksInstalled) {
                            onInstallHooks(true)
                        } else {
                            onToggleAgentRouting(!snap.approvalsEnabled)
                        }
                    },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSendTestApproval()
                    }
                )
                .padding(horizontal = (14f * scale).dp)
                .testTag("agent_guard_pill")
        ) {
            Box(
                modifier = Modifier
                    .size((8f * scale).dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                fontFamily = fontFamily,
                fontSize = (13f * scale).sp,
                color = TockColors.DarkText
            )
        }
    }
}

@Composable
private fun MetricsGrid(
    snap: PcDashboardSnapshot,
    scale: Float,
    fontFamily: FontFamily,
    onInstallHooks: () -> Unit,
    onSendTestApproval: () -> Unit
) {
    val st = snap.stats
    val gap = (14f * scale).dp

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(gap)
    ) {
        // Row 1: CPU + Memory
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            MetricTile(
                title = "CPU",
                value = "${st.cpuPct.roundToInt()}%",
                subtitle = buildString {
                    append(st.cpuName.ifEmpty { st.os })
                    st.cpuTempC?.let { append(" · ${it.roundToInt()}°C") }
                },
                progress = st.cpuPct / 100f,
                accentColor = if (st.cpuPct > 85f) TockColors.SystemRed else TockColors.DarkText,
                history = st.cpuHistory,
                scale = scale,
                fontFamily = fontFamily,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )

            MetricTile(
                title = "MEMORY",
                value = "${st.ramPct.roundToInt()}%",
                subtitle = "${st.ramUsedGb} / ${st.ramTotalGb} GB",
                progress = st.ramPct / 100f,
                accentColor = if (st.ramPct > 88f) TockColors.SystemOrange else TockColors.DarkText,
                history = st.ramHistory,
                scale = scale,
                fontFamily = fontFamily,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }

        // Row 2: GPU / Storage + Network / Agents
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            GpuDiskTile(
                stats = st,
                scale = scale,
                fontFamily = fontFamily,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )

            NetworkAgentsTile(
                snap = snap,
                scale = scale,
                fontFamily = fontFamily,
                onInstallHooks = onInstallHooks,
                onSendTestApproval = onSendTestApproval,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    subtitle: String,
    progress: Float,
    accentColor: Color,
    history: List<Float>,
    scale: Float,
    fontFamily: FontFamily,
    modifier: Modifier = Modifier
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "metricProgress_$title"
    )
    val radius = (22f * scale).dp

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(Color(0xFFF6F6F8))
            .border(1.dp, TockColors.LightSurface, RoundedCornerShape(radius))
            .padding(horizontal = (18f * scale).dp, vertical = (14f * scale).dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontFamily = fontFamily,
                        fontSize = (11f * scale).sp,
                        letterSpacing = 0.8.sp,
                        color = TockColors.Gray
                    )
                    Text(
                        text = value,
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = (36f * scale).sp,
                        color = accentColor
                    )
                }

                if (history.size >= 2) {
                    SparklineChart(
                        points = history,
                        strokeColor = accentColor,
                        modifier = Modifier
                            .width((120f * scale).dp)
                            .height((42f * scale).dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy((6f * scale).dp)) {
                AnimatedCapsuleBar(
                    fractionProvider = { animatedProgress },
                    fillColor = accentColor,
                    height = (5f * scale).dp
                )
                Text(
                    text = subtitle,
                    fontFamily = fontFamily,
                    fontSize = (12f * scale).sp,
                    color = TockColors.Gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GpuDiskTile(
    stats: PcSystemStats,
    scale: Float,
    fontFamily: FontFamily,
    modifier: Modifier = Modifier
) {
    val gpuPctAnim by animateFloatAsState(
        targetValue = ((stats.gpuPct ?: 0f) / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "gpuPct"
    )
    val diskPctAnim by animateFloatAsState(
        targetValue = (stats.diskPct / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "diskPct"
    )
    val radius = (22f * scale).dp

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(Color(0xFFF6F6F8))
            .border(1.dp, TockColors.LightSurface, RoundedCornerShape(radius))
            .padding(horizontal = (18f * scale).dp, vertical = (14f * scale).dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // GPU section
            Column(verticalArrangement = Arrangement.spacedBy((5f * scale).dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stats.gpuName ?: "GPU",
                        fontFamily = fontFamily,
                        fontSize = (12f * scale).sp,
                        color = TockColors.Gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stats.gpuPct?.let { "${it.roundToInt()}%" } ?: "Idle",
                        fontFamily = fontFamily,
                        fontSize = (15f * scale).sp,
                        color = TockColors.DarkText
                    )
                }
                AnimatedCapsuleBar(
                    fractionProvider = { gpuPctAnim },
                    fillColor = TockColors.DarkText,
                    height = (5f * scale).dp
                )
            }

            // Disk section
            Column(verticalArrangement = Arrangement.spacedBy((5f * scale).dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "STORAGE · ${stats.diskUsedGb} / ${stats.diskTotalGb} GB",
                        fontFamily = fontFamily,
                        fontSize = (12f * scale).sp,
                        color = TockColors.Gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${stats.diskPct.roundToInt()}%",
                        fontFamily = fontFamily,
                        fontSize = (15f * scale).sp,
                        color = if (stats.diskPct > 90f) TockColors.SystemRed else TockColors.DarkText
                    )
                }
                AnimatedCapsuleBar(
                    fractionProvider = { diskPctAnim },
                    fillColor = if (stats.diskPct > 90f) TockColors.SystemRed else TockColors.Gray,
                    height = (5f * scale).dp
                )
            }
        }
    }
}

@Composable
private fun NetworkAgentsTile(
    snap: PcDashboardSnapshot,
    scale: Float,
    fontFamily: FontFamily,
    onInstallHooks: () -> Unit,
    onSendTestApproval: () -> Unit,
    modifier: Modifier = Modifier
) {
    val st = snap.stats
    val radius = (22f * scale).dp
    val hooks = snap.hooks

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(Color(0xFFF6F6F8))
            .border(1.dp, TockColors.LightSurface, RoundedCornerShape(radius))
            .padding(horizontal = (18f * scale).dp, vertical = (14f * scale).dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "NETWORK",
                        fontFamily = fontFamily,
                        fontSize = (11f * scale).sp,
                        letterSpacing = 0.8.sp,
                        color = TockColors.Gray
                    )
                    Spacer(Modifier.height((3f * scale).dp))
                    Text(
                        text = "↓ ${formatByteRate(st.netDownBps)}   ↑ ${formatByteRate(st.netUpBps)}",
                        fontFamily = fontFamily,
                        fontSize = (16f * scale).sp,
                        color = TockColors.DarkText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Active Agents / Quick Action footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val activeText = if (st.activeAgents.isNotEmpty()) {
                    "Running: ${st.activeAgents.joinToString(", ")}"
                } else if (hooks.anyInstalled) {
                    val list = buildList {
                        if (hooks.claude) add("Claude")
                        if (hooks.codex) add("Codex")
                        if (hooks.cursor) add("Cursor")
                    }.joinToString(" · ")
                    "Hooks ready: $list"
                } else {
                    "No AI agent hooks linked yet"
                }
                Text(
                    text = activeText,
                    fontFamily = fontFamily,
                    fontSize = (12f * scale).sp,
                    color = TockColors.Gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(Modifier.width((8f * scale).dp))
                Text(
                    text = if (hooks.anyInstalled) "Test" else "Enable",
                    fontFamily = fontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = (12f * scale).sp,
                    color = TockColors.DarkText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(TockColors.LightSurface)
                        .clickable {
                            if (hooks.anyInstalled) onSendTestApproval() else onInstallHooks()
                        }
                        .padding(horizontal = (11f * scale).dp, vertical = (5f * scale).dp)
                        .testTag("agent_action_chip")
                )
            }
        }
    }
}

@Composable
private fun AgentApprovalFocusCard(
    card: AgentApprovalCard,
    queuedCount: Int,
    serverClockOffsetMs: Long,
    scale: Float,
    fontFamily: FontFamily,
    onDecide: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var armedHighRisk by remember(card.id) { mutableStateOf(false) }
    var remainingSec by remember(card.id) { mutableLongStateOf(0L) }
    var totalDurationMs by remember(card.id) {
        mutableLongStateOf((card.expiresAtMs - card.createdAtMs).coerceAtLeast(1000L))
    }

    LaunchedEffect(card.id, serverClockOffsetMs) {
        while (true) {
            val adjNow = System.currentTimeMillis() + serverClockOffsetMs
            val leftMs = (card.expiresAtMs - adjNow).coerceAtLeast(0L)
            remainingSec = (leftMs + 999L) / 1000L
            delay(250L)
        }
    }

    LaunchedEffect(armedHighRisk) {
        if (armedHighRisk) {
            delay(3000L)
            armedHighRisk = false
        }
    }

    val radius = (24f * scale).dp
    val adjNow = System.currentTimeMillis() + serverClockOffsetMs
    val timeFrac = ((card.expiresAtMs - adjNow).toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(radius))
            .background(Color(0xFFF6F6F8))
            .border(
                width = if (card.highRisk) 1.5.dp else 1.dp,
                color = if (card.highRisk) TockColors.SystemOrange.copy(alpha = 0.55f) else TockColors.LightSurface,
                shape = RoundedCornerShape(radius)
            )
            .padding((20f * scale).dp)
            .testTag("agent_approval_card_${card.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Meta: Source, Project, Risk, Countdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((8f * scale).dp)
                ) {
                    Text(
                        text = card.source,
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = (12f * scale).sp,
                        color = TockColors.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(TockColors.DarkText)
                            .padding(horizontal = (10f * scale).dp, vertical = (4f * scale).dp)
                    )
                    Text(
                        text = "${card.project} · ${card.tool}",
                        fontFamily = fontFamily,
                        fontSize = (15f * scale).sp,
                        fontWeight = FontWeight.Medium,
                        color = TockColors.DarkText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (card.highRisk) {
                        Text(
                            text = "HIGH RISK",
                            fontFamily = fontFamily,
                            fontSize = (10f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF9A5500),
                            modifier = Modifier
                                .clip(RoundedCornerShape(100.dp))
                                .background(TockColors.SystemYellow.copy(alpha = 0.35f))
                                .padding(horizontal = (8f * scale).dp, vertical = (3f * scale).dp)
                        )
                    }
                }

                Text(
                    text = if (queuedCount > 0) "${remainingSec}s · +$queuedCount" else "${remainingSec}s",
                    fontFamily = fontFamily,
                    fontSize = (13f * scale).sp,
                    color = TockColors.Gray
                )
            }

            // Detail Preview (scrollable command / file path / diff)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = (10f * scale).dp)
                    .clip(RoundedCornerShape((14f * scale).dp))
                    .background(TockColors.White)
                    .border(1.dp, TockColors.LightSurface, RoundedCornerShape((14f * scale).dp))
                    .padding((12f * scale).dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = card.detail.ifBlank { card.description ?: card.cwd },
                    fontFamily = FontFamily.Monospace,
                    fontSize = (13f * scale).sp,
                    lineHeight = (18f * scale).sp,
                    color = TockColors.DarkText
                )
            }

            // Expiry Bar + Deny / Allow Actions
            Column(verticalArrangement = Arrangement.spacedBy((10f * scale).dp)) {
                AnimatedCapsuleBar(
                    fractionProvider = { timeFrac },
                    fillColor = if (card.highRisk) TockColors.SystemOrange else TockColors.DarkText,
                    height = (3.5f * scale).dp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((12f * scale).dp)
                ) {
                    ApprovalActionButton(
                        label = "Deny",
                        backgroundColor = Color(0xFFFFEBEA),
                        contentColor = TockColors.SystemRed,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDecide("deny")
                        },
                        scale = scale,
                        fontFamily = fontFamily,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("approval_deny_btn")
                    )

                    val allowBg = if (armedHighRisk) TockColors.SystemOrange else TockColors.DarkText
                    val allowLabel = if (armedHighRisk) "Tap again to Allow" else "Allow"
                    ApprovalActionButton(
                        label = allowLabel,
                        backgroundColor = allowBg,
                        contentColor = TockColors.White,
                        onClick = {
                            if (card.highRisk && !armedHighRisk) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                armedHighRisk = true
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDecide("allow")
                            }
                        },
                        scale = scale,
                        fontFamily = fontFamily,
                        modifier = Modifier
                            .weight(1.35f)
                            .testTag("approval_allow_btn")
                    )
                }
            }
        }
    }
}

@Composable
private fun ApprovalActionButton(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    scale: Float,
    fontFamily: FontFamily,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressScale = rememberTockPressScale(interaction, pressedScale = 0.96f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height((44f * scale).dp)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .clip(RoundedCornerShape(100.dp))
            .background(backgroundColor)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    ) {
        Text(
            text = label,
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = (14f * scale).sp,
            color = contentColor
        )
    }
}

@Composable
private fun AnimatedCapsuleBar(
    fractionProvider: () -> Float,
    fillColor: Color,
    height: androidx.compose.ui.unit.Dp
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val frac = fractionProvider().coerceIn(0f, 1f)
        val r = size.height / 2f
        drawRoundRect(
            color = TockColors.LightGray,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(r, r)
        )
        val fillW = size.width * frac
        if (fillW > 1f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset.Zero,
                size = Size(fillW, size.height),
                cornerRadius = CornerRadius(r, r)
            )
        }
    }
}

@Composable
private fun SparklineChart(
    points: List<Float>,
    strokeColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        val w = size.width
        val h = size.height
        val padY = h * 0.10f
        val usableH = (h - padY * 2f).coerceAtLeast(1f)
        val stepX = w / (points.size - 1).coerceAtLeast(1)

        val linePath = Path()
        val fillPath = Path()
        points.forEachIndexed { idx, rawVal ->
            val v = (rawVal / 100f).coerceIn(0f, 1f)
            val x = idx * stepX
            val y = h - padY - v * usableH
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(strokeColor.copy(alpha = 0.14f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = strokeColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun StatsEmptyMessage(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val fontFamily = rememberNoDramaFontFamily()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            fontFamily = fontFamily,
            fontSize = 24.sp,
            color = TockColors.DarkText
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = subtitle,
            fontFamily = fontFamily,
            fontSize = 14.sp,
            color = TockColors.Gray,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = onAction,
            shape = RoundedCornerShape(100.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TockColors.SystemYellow)
        ) {
            Text(actionLabel, color = TockColors.DarkText)
        }
    }
}
