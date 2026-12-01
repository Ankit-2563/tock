package com.tock

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk + in-memory LRU cache for desktop app metadata, decoded icons,
 * and user-defined icon order so refreshes never overwrite custom arrangements.
 */
object BridgeCache {
    private const val CACHE_FILE = "bridge_apps_cache.json"
    private const val ORDER_FILE = "bridge_app_order.json"
    private val iconMemoryCache = object : LruCache<String, ImageBitmap>(128) {}

    fun getCachedIcon(appId: String, iconBase64: String): ImageBitmap? {
        if (iconBase64.isEmpty()) return null
        val key = "$appId:${iconBase64.hashCode()}"
        iconMemoryCache.get(key)?.let { return it }

        return try {
            val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            if (bmp != null) {
                iconMemoryCache.put(key, bmp)
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }

    /** Pure helper to merge refreshed desktop apps with a user-saved ID ordering. */
    fun mergeOrder(freshApps: List<BridgeApp>, savedOrder: List<String>): List<BridgeApp> {
        if (savedOrder.isEmpty()) return freshApps
        val rank = HashMap<String, Int>(savedOrder.size)
        savedOrder.forEachIndexed { idx, id -> rank[id] = idx }
        val known = freshApps.filter { it.id in rank }.sortedBy { rank[it.id] }
        val added = freshApps.filter { it.id !in rank }
        return known + added
    }

    suspend fun loadCustomOrder(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        val file = File(ctx.filesDir, ORDER_FILE)
        if (!file.exists()) return@withContext emptyList()
        try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotEmpty() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun saveCustomOrder(ctx: Context, ids: List<String>) = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            ids.forEach { arr.put(it) }
            File(ctx.filesDir, ORDER_FILE).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    suspend fun mergeWithSavedOrder(ctx: Context, freshApps: List<BridgeApp>): List<BridgeApp> {
        val order = loadCustomOrder(ctx)
        return mergeOrder(freshApps, order)
    }

    suspend fun loadApps(ctx: Context): List<BridgeApp> = withContext(Dispatchers.IO) {
        val file = File(ctx.filesDir, CACHE_FILE)
        if (!file.exists()) return@withContext emptyList()
        try {
            val arr = JSONArray(file.readText())
            val parsed = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                BridgeApp(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    iconBase64 = obj.optString("icon_b64", "")
                )
            }
            val order = loadCustomOrder(ctx)
            mergeOrder(parsed, order)
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun saveApps(ctx: Context, apps: List<BridgeApp>) = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            for (app in apps) {
                arr.put(
                    JSONObject().apply {
                        put("id", app.id)
                        put("name", app.name)
                        put("icon_b64", app.iconBase64)
                    }
                )
            }
            File(ctx.filesDir, CACHE_FILE).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    fun clear(ctx: Context) {
        iconMemoryCache.evictAll()
        try {
            File(ctx.filesDir, CACHE_FILE).delete()
            File(ctx.filesDir, ORDER_FILE).delete()
        } catch (_: Exception) {
        }
    }
}
