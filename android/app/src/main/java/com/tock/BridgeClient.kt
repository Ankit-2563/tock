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

    suspend fun fetchSystemStats(ctx: Context): Result<PcDashboardSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val key = BridgeCrypto.loadSessionKey(ctx) ?: error("Not paired")
                var ip = BridgeCrypto.loadBridgeIp(ctx)
                var port = BridgeCrypto.loadBridgePort(ctx)
                if (ip == null) {
                    val resolved = resolvePairedEndpoint(ctx)
                        ?: error(if (!BridgeCrypto.isPaired(ctx)) "Not paired" else "Laptop offline on WiFi")
                    ip = resolved.first
                    port = resolved.second
                }

                val conn = try {
                    openConn(makeUrl(ip, port, "/system_stats"), "GET").apply {
                        setRequestProperty("X-Tock-Sig", BridgeCrypto.hmacSign(key, ByteArray(0)))
                        responseCode
                    }
                } catch (_: Exception) {
                    val resolved = resolvePairedEndpoint(ctx)
                        ?: error("Laptop unreachable on WiFi")
                    openConn(makeUrl(resolved.first, resolved.second, "/system_stats"), "GET").apply {
                        setRequestProperty("X-Tock-Sig", BridgeCrypto.hmacSign(key, ByteArray(0)))
                    }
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
                    error("system_stats failed: $code")
                }

                val b64 = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val root = JSONObject(BridgeCrypto.decryptBase64(key, b64))
                parseDashboardSnapshot(root)
            }
        }

    suspend fun decideAgentApproval(
        ctx: Context,
        approvalId: String,
        decision: String,
        value: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val key = BridgeCrypto.loadSessionKey(ctx) ?: error("Not paired")
            val ip = BridgeCrypto.loadBridgeIp(ctx)
                ?: resolvePairedEndpoint(ctx)?.first
                ?: error("Laptop offline")
            val port = BridgeCrypto.loadBridgePort(ctx)

            val plainJson = JSONObject().apply {
                put("id", approvalId)
                put("decision", decision)
                if (value != null) put("value", value)
            }.toString()
            val encBody = BridgeCrypto.encrypt(key, plainJson.toByteArray())
            val b64Body = Base64.encode(encBody, Base64.NO_WRAP)
            val sig = BridgeCrypto.hmacSign(key, b64Body)

            val conn = openConn(makeUrl(ip, port, "/agent_decide"), "POST").apply {
                doOutput = true
                setRequestProperty("X-Tock-Sig", sig)
            }
            conn.outputStream.write(b64Body)
            conn.outputStream.close()

            val code = conn.responseCode
            if (code != 200) {
                conn.disconnect()
                return@runCatching false
            }
            val b64Rsp = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            JSONObject(BridgeCrypto.decryptBase64(key, b64Rsp)).optBoolean("ok", false)
        }
    }

    suspend fun configureAgentHooks(
        ctx: Context,
        install: Boolean? = null,
        enabled: Boolean? = null,
        sendTest: Boolean = false
    ): Result<Pair<Boolean, AgentHooksStatus>> = withContext(Dispatchers.IO) {
        runCatching {
            val key = BridgeCrypto.loadSessionKey(ctx) ?: error("Not paired")
            val ip = BridgeCrypto.loadBridgeIp(ctx)
                ?: resolvePairedEndpoint(ctx)?.first
                ?: error("Laptop offline")
            val port = BridgeCrypto.loadBridgePort(ctx)

            val plainJson = JSONObject().apply {
                if (install != null) put("install", install)
                if (enabled != null) put("enabled", enabled)
                if (sendTest) put("test", true)
            }.toString()
            val encBody = BridgeCrypto.encrypt(key, plainJson.toByteArray())
            val b64Body = Base64.encode(encBody, Base64.NO_WRAP)
            val sig = BridgeCrypto.hmacSign(key, b64Body)

            val conn = openConn(makeUrl(ip, port, "/agent_hooks"), "POST").apply {
                doOutput = true
                setRequestProperty("X-Tock-Sig", sig)
            }
            conn.outputStream.write(b64Body)
            conn.outputStream.close()

            val code = conn.responseCode
            if (code != 200) {
                conn.disconnect()
                error("agent_hooks failed: $code")
            }
            val b64Rsp = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val obj = JSONObject(BridgeCrypto.decryptBase64(key, b64Rsp))
            val hooksObj = obj.optJSONObject("hooks") ?: JSONObject()
            val status = AgentHooksStatus(
                claude = hooksObj.optBoolean("claude", false),
                codex = hooksObj.optBoolean("codex", false),
                cursor = hooksObj.optBoolean("cursor", false)
            )
            obj.optBoolean("approvals_enabled", true) to status
        }
    }
}

internal fun parseDashboardSnapshot(root: JSONObject): PcDashboardSnapshot {
    val st = root.optJSONObject("stats") ?: JSONObject()
    val cpuHistArr = st.optJSONArray("cpu_history")
    val cpuHist = if (cpuHistArr != null) {
        (0 until cpuHistArr.length()).map { cpuHistArr.optDouble(it, 0.0).toFloat() }
    } else emptyList()

    val ramHistArr = st.optJSONArray("ram_history")
    val ramHist = if (ramHistArr != null) {
        (0 until ramHistArr.length()).map { ramHistArr.optDouble(it, 0.0).toFloat() }
    } else emptyList()

    val agentsArr = st.optJSONArray("active_agents")
    val agents = if (agentsArr != null) {
        (0 until agentsArr.length()).mapNotNull { agentsArr.optString(it).takeIf { s -> s.isNotBlank() } }
    } else emptyList()

    val stats = PcSystemStats(
        hostname = st.optString("hostname", ""),
        os = st.optString("os", ""),
        osVersion = st.optString("os_version", ""),
        cpuName = st.optString("cpu_name", ""),
        cpuPct = st.optDouble("cpu_pct", 0.0).toFloat(),
        cpuTempC = if (st.has("cpu_temp_c") && !st.isNull("cpu_temp_c")) st.optDouble("cpu_temp_c").toFloat() else null,
        ramUsedGb = st.optDouble("ram_used_gb", 0.0).toFloat(),
        ramTotalGb = st.optDouble("ram_total_gb", 0.0).toFloat(),
        ramPct = st.optDouble("ram_pct", 0.0).toFloat(),
        gpuName = if (st.has("gpu_name") && !st.isNull("gpu_name")) st.optString("gpu_name").takeIf { it.isNotBlank() } else null,
        gpuPct = if (st.has("gpu_pct") && !st.isNull("gpu_pct")) st.optDouble("gpu_pct").toFloat() else null,
        gpuTempC = if (st.has("gpu_temp_c") && !st.isNull("gpu_temp_c")) st.optDouble("gpu_temp_c").toFloat() else null,
        diskUsedGb = st.optDouble("disk_used_gb", 0.0).toFloat(),
        diskTotalGb = st.optDouble("disk_total_gb", 0.0).toFloat(),
        diskPct = st.optDouble("disk_pct", 0.0).toFloat(),
        netDownBps = st.optDouble("net_down_bps", 0.0),
        netUpBps = st.optDouble("net_up_bps", 0.0),
        batteryPct = if (st.has("battery_pct") && !st.isNull("battery_pct")) st.optInt("battery_pct") else null,
        batteryCharging = if (st.has("battery_charging") && !st.isNull("battery_charging")) st.optBoolean("battery_charging") else null,
        uptimeSec = st.optLong("uptime_sec", 0L),
        cpuHistory = cpuHist,
        ramHistory = ramHist,
        activeAgents = agents
    )

    val appArr = root.optJSONArray("approvals")
    val approvals = if (appArr != null) {
        (0 until appArr.length()).map { i ->
            val a = appArr.getJSONObject(i)
            AgentApprovalCard(
                id = a.optString("id", ""),
                source = a.optString("source", "Agent"),
                session = a.optString("session", ""),
                project = a.optString("project", "Workspace"),
                cwd = a.optString("cwd", ""),
                tool = a.optString("tool", "Run action"),
                detail = a.optString("detail", ""),
                description = if (a.has("description") && !a.isNull("description")) a.optString("description") else null,
                createdAtMs = a.optLong("created_at_ms", 0L),
                expiresAtMs = a.optLong("expires_at_ms", 0L),
                highRisk = a.optBoolean("high_risk", true),
                kind = a.optString("kind", "permission")
            )
        }
    } else emptyList()

    val hooksObj = root.optJSONObject("hooks") ?: JSONObject()
    val hooks = AgentHooksStatus(
        claude = hooksObj.optBoolean("claude", false),
        codex = hooksObj.optBoolean("codex", false),
        cursor = hooksObj.optBoolean("cursor", false)
    )

    return PcDashboardSnapshot(
        stats = stats,
        approvals = approvals,
        approvalsEnabled = root.optBoolean("approvals_enabled", true),
        hooks = hooks,
        serverNowMs = root.optLong("server_now_ms", System.currentTimeMillis())
    )
}
