package com.tock

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A single app returned by the desktop bridge. */
data class BridgeApp(
    val id: String,
    val name: String,
    val iconBase64: String
)

/** Live hardware telemetry snapshot from paired Windows, macOS, or Linux machine. */
@Immutable
data class PcSystemStats(
    val hostname: String = "",
    val os: String = "",
    val osVersion: String = "",
    val cpuName: String = "",
    val cpuPct: Float = 0f,
    val cpuTempC: Float? = null,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val ramPct: Float = 0f,
    val gpuName: String? = null,
    val gpuPct: Float? = null,
    val gpuTempC: Float? = null,
    val diskUsedGb: Float = 0f,
    val diskTotalGb: Float = 0f,
    val diskPct: Float = 0f,
    val netDownBps: Double = 0.0,
    val netUpBps: Double = 0.0,
    val batteryPct: Int? = null,
    val batteryCharging: Boolean? = null,
    val uptimeSec: Long = 0L,
    val cpuHistory: List<Float> = emptyList(),
    val ramHistory: List<Float> = emptyList(),
    val activeAgents: List<String> = emptyList()
)

/** AI coding agent permission card waiting for phone decision (Claude Code / Codex / Cursor). */
@Immutable
data class AgentApprovalCard(
    val id: String,
    val source: String,
    val session: String,
    val project: String,
    val cwd: String,
    val tool: String,
    val detail: String,
    val description: String? = null,
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val highRisk: Boolean = true,
    val kind: String = "permission"
)

@Immutable
data class AgentHooksStatus(
    val claude: Boolean = false,
    val codex: Boolean = false,
    val cursor: Boolean = false
) {
    val anyInstalled: Boolean get() = claude || codex || cursor
}

@Immutable
data class PcDashboardSnapshot(
    val stats: PcSystemStats,
    val approvals: List<AgentApprovalCard> = emptyList(),
    val approvalsEnabled: Boolean = true,
    val hooks: AgentHooksStatus = AgentHooksStatus(),
    val serverNowMs: Long = System.currentTimeMillis()
)

/** Pairing / connection state shown in the Hot Apps launcher UI. */
sealed class BridgeState {
    /** Scanning WiFi for a desktop bridge. */
    object Discovering : BridgeState()

    /** Found a bridge (or waiting for one); mobile displays [pin] for the user to enter on laptop. */
    data class ShowingPairingCode(
        val pin: String,
        val ip: String?,
        val port: Int,
        val hostname: String
    ) : BridgeState()

    /** Paired; loading the app list (may already have cached apps). */
    data class LoadingApps(val ip: String, val port: Int) : BridgeState()

    /** Ready to show Hot Apps grid. */
    data class Ready(
        val ip: String,
        val port: Int,
        val apps: List<BridgeApp>,
        val deviceName: String = ""
    ) : BridgeState()

    /** An error occurred. */
    data class Error(val message: String) : BridgeState()
}

/** Shared singleton state for the bridge connection. */
object BridgeStateHolder {
    private val _state = MutableStateFlow<BridgeState>(BridgeState.Discovering)
    val state: StateFlow<BridgeState> = _state.asStateFlow()

    fun update(s: BridgeState) {
        _state.value = s
    }
}
