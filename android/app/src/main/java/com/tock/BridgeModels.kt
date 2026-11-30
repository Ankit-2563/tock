package com.tock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A single app returned by the desktop bridge. */
data class BridgeApp(
    val id: String,
    val name: String,
    val iconBase64: String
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
