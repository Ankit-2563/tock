package com.tock

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

private const val TAG = "BridgeDiscovery"
private const val DISCOVER_PORT = 7440
private const val HTTP_PORT = 7439
private const val BROADCAST_MSG = "TOCK_DISCOVER"
private const val TIMEOUT_MS = 3000

/**
 * Sends a UDP broadcast on the LAN and listens for Tock Bridge replies.
 *
 * Response format (newline-separated):
 *   TOCK_BRIDGE
 *   {ip}
 *   {port}
 *   {fingerprint}
 *   {hostname}
 */
data class DiscoveredBridge(
    val ip: String,
    val port: Int,
    val fingerprint: String,
    val hostname: String
)

object BridgeDiscovery {

    suspend fun discover(): List<DiscoveredBridge> = withContext(Dispatchers.IO) {
        val results = mutableListOf<DiscoveredBridge>()
        try {
            val socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = TIMEOUT_MS
            }

            // Send broadcast
            val sendBuf = BROADCAST_MSG.toByteArray()
            val broadcast = InetAddress.getByName("255.255.255.255")
            socket.send(DatagramPacket(sendBuf, sendBuf.size, broadcast, DISCOVER_PORT))

            // Collect replies until timeout
            val recvBuf = ByteArray(1024)
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                try {
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length)
                    val parts = msg.trim().lines()
                    if (parts.size >= 5 && parts[0] == "TOCK_BRIDGE") {
                        results.add(
                            DiscoveredBridge(
                                ip = parts[1],
                                port = parts[2].toIntOrNull() ?: HTTP_PORT,
                                fingerprint = parts[3],
                                hostname = parts[4]
                            )
                        )
                    }
                } catch (_: Exception) {
                    // timeout or bad packet – stop waiting
                    break
                }
            }
            socket.close()
        } catch (e: Exception) {
            Log.e(TAG, "Discovery error", e)
        }
        results
    }
}
