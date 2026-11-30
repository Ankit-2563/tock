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
 * Disk + in-memory LRU cache for desktop app metadata and decoded icons.
 * Allows Hot Apps to render immediately on swipe-up without waiting for network.
 */
object BridgeCache {
    private const val CACHE_FILE = "bridge_apps_cache.json"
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

    suspend fun loadApps(ctx: Context): List<BridgeApp> = withContext(Dispatchers.IO) {
        val file = File(ctx.filesDir, CACHE_FILE)
        if (!file.exists()) return@withContext emptyList()
        try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                BridgeApp(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    iconBase64 = obj.optString("icon_b64", "")
                )
            }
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
        } catch (_: Exception) {
        }
    }
}
