package com.tock

import android.content.Context
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

private const val TIMEOUT_MS = 6_000
private const val APPS_READ_TIMEOUT_MS = 25_000

data class BridgePingInfo(
    val hostname: String,
    val paired: Boolean,
    val fingerprint: String
)

data class PairStatusResult(
    val paired: Boolean,
    val sessionKeyHex: String = "",
    val fingerprint: String = ""
)

/**
 * HTTP client that talks to the Tock Bridge desktop server over LAN WiFi.
 * All authenticated request/response bodies are AES-256-GCM encrypted.
 */
object BridgeClient {

    private fun makeUrl(ip: String, port: Int, path: String) =
        URL("http://$ip:$port$path")

    private fun openConn(url: URL, method: String): HttpURLConnection =
        (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Content-Type", "text/plain")
            setRequestProperty("Accept", "text/plain, application/json")
        }

    suspend fun ping(ip: String, port: Int): Result<BridgePingInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConn(makeUrl(ip, port, "/ping"), "GET")
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val obj = JSONObject(body)
            BridgePingInfo(
                hostname = obj.optString("hostname", ""),
                paired = obj.optBoolean("paired", false),
                fingerprint = obj.optString("fingerprint", "")
            )
        }
    }

    /**
     * Registers the mobile-generated 6-digit pairing code with the desktop bridge.
     */
    suspend fun pairInit(ip: String, port: Int, pin: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = makeUrl(ip, port, "/pair_init")
                val conn = openConn(url, "POST").apply {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val payload = JSONObject().apply {
                    put("pin", pin)
                    put("device_name", Build.MODEL ?: "Android")
                }.toString()
                OutputStreamWriter(conn.outputStream).use { it.write(payload) }
                val code = conn.responseCode
                conn.disconnect()
                if (code != 200) error("pair_init failed ($code)")
            }
        }

    /**
     * Polls whether the user entered the matching 6-digit PIN in the desktop app.
     */
    suspend fun pollPairStatus(ip: String, port: Int, pin: String): Result<PairStatusResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = openConn(makeUrl(ip, port, "/pair_status?pin=$pin"), "GET")
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val obj = JSONObject(body)
                PairStatusResult(
                    paired = obj.optBoolean("paired", false),
                    sessionKeyHex = obj.optString("session_key", ""),
                    fingerprint = obj.optString("fingerprint", "")
                )
            }
        }

    /**
     * Ensures the saved bridge IP is still reachable on the current WiFi;
     * if DHCP changed the laptop's IP, automatically re-discovers by fingerprint.
     */
    suspend fun resolvePairedEndpoint(ctx: Context): Pair<String, Int>? {
        val savedIp = BridgeCrypto.loadBridgeIp(ctx)
        val savedPort = BridgeCrypto.loadBridgePort(ctx)
        if (savedIp != null) {
            val pingRes = ping(savedIp, savedPort)
            if (pingRes.isSuccess) {
                val info = pingRes.getOrThrow()
                if (!info.paired) {
                    BridgeCrypto.clearSession(ctx)
                    BridgeCache.clear(ctx)
                    return null
                }
                return savedIp to savedPort
            }
        }

        val savedFp = BridgeCrypto.loadFingerprint(ctx)
        val discovered = BridgeDiscovery.discover()
        val match = discovered.firstOrNull { savedFp.isNotEmpty() && it.fingerprint == savedFp }
            ?: discovered.firstOrNull()
            ?: return null

        val pingRes = ping(match.ip, match.port)
        if (pingRes.isSuccess && !pingRes.getOrThrow().paired) {
            BridgeCrypto.clearSession(ctx)
            BridgeCache.clear(ctx)
            return null
        }

        BridgeCrypto.updateEndpoint(ctx, match.ip, match.port, match.hostname)
        return match.ip to match.port
    }

    /**
     * Checks if the paired desktop bridge still considers this device paired.
     * Returns false ONLY when the desktop explicitly responds with paired=false
     * (or 401/403), so transient WiFi hiccups don't falsely unpair.
     */
    suspend fun isDesktopStillPaired(ctx: Context): Boolean {
        val ip = BridgeCrypto.loadBridgeIp(ctx) ?: return false
        val port = BridgeCrypto.loadBridgePort(ctx)
        val info = ping(ip, port).getOrNull() ?: return true // unreachable != unpaired
        if (!info.paired) {
            BridgeCrypto.clearSession(ctx)
            BridgeCache.clear(ctx)
            return false
        }
        return true
    }

    suspend fun fetchApps(ctx: Context): Result<List<BridgeApp>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val key = BridgeCrypto.loadSessionKey(ctx) ?: error("Not paired")
                val (ip, port) = resolvePairedEndpoint(ctx)
                    ?: error(if (!BridgeCrypto.isPaired(ctx)) "Device unpaired" else "Bridge offline on WiFi")

                val url = makeUrl(ip, port, "/apps")
                val conn = openConn(url, "GET").apply {
                    readTimeout = APPS_READ_TIMEOUT_MS
                    setRequestProperty("X-Tock-Sig", BridgeCrypto.hmacSign(key, ByteArray(0)))
                }

                val code = conn.responseCode
                if (code == 401 || code == 403) {
                    conn.disconnect()
                    BridgeCrypto.clearSession(ctx)
                    BridgeCache.clear(ctx)
                    error("Session unpaired ($code)")
                }
                if (code != 200) {
                    conn.disconnect()
                    error("fetchApps failed: $code")
                }

                val b64 = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val plainJson = BridgeCrypto.decryptBase64(key, b64)
                val arr = JSONArray(plainJson)
                val rawApps = (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    BridgeApp(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        iconBase64 = obj.optString("icon_b64", "")
                    )
                }
                val mergedApps = BridgeCache.mergeWithSavedOrder(ctx, rawApps)
                BridgeCache.saveApps(ctx, mergedApps)
                mergedApps
            }
        }

    suspend fun reorderApps(ctx: Context, orderedIds: List<String>): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                BridgeCache.saveCustomOrder(ctx, orderedIds)
                val key = BridgeCrypto.loadSessionKey(ctx) ?: return@runCatching false
                val (ip, port) = resolvePairedEndpoint(ctx) ?: return@runCatching false

                val plainJson = JSONObject().apply {
                    put("ids", JSONArray(orderedIds))
                }.toString()
                val encBody = BridgeCrypto.encrypt(key, plainJson.toByteArray())
                val b64Body = Base64.encode(encBody, Base64.NO_WRAP)
                val sig = BridgeCrypto.hmacSign(key, b64Body)

                val url = makeUrl(ip, port, "/reorder_apps")
                val conn = openConn(url, "POST").apply {
                    doOutput = true
                    setRequestProperty("X-Tock-Sig", sig)
                }
                conn.outputStream.write(b64Body)
                conn.outputStream.close()

                val code = conn.responseCode
                conn.disconnect()
                code == 200
            }
        }

    suspend fun launchApp(ctx: Context, appId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val key = BridgeCrypto.loadSessionKey(ctx) ?: error("Not paired")
                val (ip, port) = resolvePairedEndpoint(ctx)
                    ?: error(if (!BridgeCrypto.isPaired(ctx)) "Device unpaired" else "Bridge offline on WiFi")

                val plainJson = JSONObject().apply { put("id", appId) }.toString()
                val encBody = BridgeCrypto.encrypt(key, plainJson.toByteArray())
                val b64Body = Base64.encode(encBody, Base64.NO_WRAP)
                val sig = BridgeCrypto.hmacSign(key, b64Body)

                val url = makeUrl(ip, port, "/launch")
                val conn = openConn(url, "POST").apply {
                    doOutput = true
                    setRequestProperty("X-Tock-Sig", sig)
                }
                conn.outputStream.write(b64Body)
                conn.outputStream.close()

                val code = conn.responseCode
                if (code == 401 || code == 403) {
                    conn.disconnect()
                    BridgeCrypto.clearSession(ctx)
                    BridgeCache.clear(ctx)
                    error("Session unpaired ($code)")
                }
                if (code != 200) {
                    conn.disconnect()
                    return@runCatching false
                }

                val b64Rsp = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val rspJson = BridgeCrypto.decryptBase64(key, b64Rsp)
                JSONObject(rspJson).optBoolean("ok", false)
            }
        }
}
