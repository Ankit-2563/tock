package com.tock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

import kotlin.math.roundToInt

/**
 * Pure helper mapping [volumeFraction] (0f..1f) and [isMuted] to speaker micro-interaction tier:
 * - 0: muted / 0 volume (diagonal cross line)
 * - 1: low range (1 wave)
 * - 2: medium range (2 waves)
 * - 3: full/high range (3 waves)
 */
fun volumeWaveLevel(volumeFraction: Float, isMuted: Boolean): Int {
    if (isMuted || volumeFraction <= 0.005f) return 0
    return when {
        volumeFraction <= 0.34f -> 1
        volumeFraction <= 0.70f -> 2
        else -> 3
    }
}

/**
 * Receives Spotify ("Device Broadcast Status") & standard Android media metadata broadcasts
 * without requiring NotificationListenerService (which triggers Play Protect fraud blocks on sideload).
 */
class TockSpotifyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        TockMediaRepository.onMediaBroadcast(context.applicationContext, intent)
    }
}

data class MediaUiState(
    val hasTrackMetadata: Boolean = false,
    val isSpotifySource: Boolean = false,
    val isPlaying: Boolean = false,
    val trackId: String = "",
    val title: String = "Not Playing",
    val artist: String = "Open Spotify to play music",
    val albumArt: ImageBitmap? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastPositionUpdateMs: Long = 0L,
    val volumeFraction: Float = 0.7f,
    val isMuted: Boolean = false,
    val preMuteVolumeFraction: Float = 0.7f,
    val outputDeviceName: String = Build.MODEL ?: "Phone"
) {
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || lastPositionUpdateMs <= 0L) return positionMs.coerceAtLeast(0L)
        val delta = (nowElapsedMs - lastPositionUpdateMs).coerceAtLeast(0L)
        val est = (positionMs + delta).coerceAtLeast(0L)
        return if (durationMs > 0L) est.coerceAtMost(durationMs) else est
    }
}

object TockMediaRepository {
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val artCache = object : LruCache<String, ImageBitmap>(32) {}
    private var receiverRegistered = false
    private val dynamicReceiver = TockSpotifyReceiver()
    @Volatile
    private var lastVolumeInteractionMs: Long = 0L
    private var lastAppliedStreamStep: Int = -1

    fun ensureRegistered(context: Context) {
        val appCtx = context.applicationContext
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction("com.spotify.music.metadatachanged")
                addAction("com.spotify.music.playbackstatechanged")
                addAction("com.spotify.music.queuechanged")
                addAction("com.android.music.metadatachanged")
                addAction("com.android.music.playstatechanged")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(dynamicReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appCtx.registerReceiver(dynamicReceiver, filter)
            }
            receiverRegistered = true
        }
        refreshVolumeAndDevice(appCtx)
    }

    fun onMediaBroadcast(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val cur = _state.value

        when (action) {
            "com.spotify.music.metadatachanged", "com.android.music.metadatachanged" -> {
                val trackId = intent.getStringExtra("id") ?: cur.trackId
                val track = intent.getStringExtra("track")?.takeIf { it.isNotBlank() } ?: cur.title
                val artist = intent.getStringExtra("artist")?.takeIf { it.isNotBlank() } ?: ""
                val lengthMs = intent.getIntExtra("length", 0).let {
                    if (it > 0) it.toLong() else intent.getLongExtra("duration", cur.durationMs)
                }
                val isSpotify = action.startsWith("com.spotify.music") || trackId.startsWith("spotify:")

                val cachedArt = if (trackId.isNotEmpty()) artCache.get(trackId) else null
                val trackChanged = trackId != cur.trackId || track != cur.title

                _state.value = cur.copy(
                    hasTrackMetadata = true,
                    isSpotifySource = isSpotify,
                    trackId = trackId,
                    title = track,
                    artist = artist,
                    albumArt = cachedArt ?: if (trackChanged) null else cur.albumArt,
                    positionMs = if (trackChanged) 0L else cur.positionMs,
                    durationMs = lengthMs.coerceAtLeast(0L),
                    lastPositionUpdateMs = SystemClock.elapsedRealtime()
                )

                if (cachedArt == null && trackId.startsWith("spotify:track:")) {
                    fetchSpotifyAlbumArt(trackId)
                }
            }

            "com.spotify.music.playbackstatechanged", "com.android.music.playstatechanged" -> {
                val playing = intent.getBooleanExtra("playing", cur.isPlaying)
                val posMs = intent.getLongExtra("playbackPosition", -1L).let {
                    if (it >= 0L) it else intent.getIntExtra("position", -1).let { i ->
                        if (i >= 0) i.toLong() else cur.currentPositionMs()
                    }
                }
                val isSpotify = action.startsWith("com.spotify.music") || cur.isSpotifySource
                _state.value = cur.copy(
                    isSpotifySource = isSpotify,
                    isPlaying = playing,
                    positionMs = posMs.coerceAtLeast(0L),
                    lastPositionUpdateMs = SystemClock.elapsedRealtime()
                )
            }
        }
        refreshVolumeAndDevice(context)
    }

    private fun fetchSpotifyAlbumArt(spotifyUri: String) {
        val rawId = spotifyUri.removePrefix("spotify:track:").trim()
        if (rawId.isEmpty()) return

        scope.launch {
            runCatching {
                val oembedUrl = URL("https://open.spotify.com/oembed?url=https://open.spotify.com/track/$rawId")
                val conn = (oembedUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                val jsonText = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val thumbUrl = JSONObject(jsonText).optString("thumbnail_url", "")
                if (thumbUrl.isNotEmpty()) {
                    val imgConn = (URL(thumbUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                    }
                    val bytes = imgConn.inputStream.readBytes()
                    imgConn.disconnect()
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    if (bmp != null) {
                        artCache.put(spotifyUri, bmp)
                        if (_state.value.trackId == spotifyUri) {
                            _state.value = _state.value.copy(albumArt = bmp)
                        }
                    }
                }
            }
        }
    }

    fun openSpotifyOrOutput(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
        }
    }

    fun openOutputSwitcher(context: Context) {
        val bluetoothIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(bluetoothIntent) }
    }

    fun togglePlayPause(context: Context) {
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        val nowPlaying = !_state.value.isPlaying
        _state.value = _state.value.copy(
            isPlaying = nowPlaying,
            positionMs = _state.value.currentPositionMs(),
            lastPositionUpdateMs = SystemClock.elapsedRealtime()
        )
    }

    fun skipNext(context: Context) {
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipPrevious(context: Context) {
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun seekToLocalEstimate(positionMs: Long) {
        _state.value = _state.value.copy(
            positionMs = positionMs.coerceAtLeast(0L),
            lastPositionUpdateMs = SystemClock.elapsedRealtime()
        )
    }

    fun setVolumeFraction(context: Context, fraction: Float): Boolean {
        val clamped = fraction.coerceIn(0f, 1f)
        lastVolumeInteractionMs = SystemClock.elapsedRealtime()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (clamped * max).roundToInt().coerceIn(0, max)
        val stepChanged = target != lastAppliedStreamStep
        if (stepChanged || am.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            lastAppliedStreamStep = target
        }
        val cur = _state.value
        val mutedNow = clamped <= 0.005f
        _state.value = cur.copy(
            volumeFraction = clamped,
            isMuted = mutedNow,
            preMuteVolumeFraction = if (!mutedNow) clamped else cur.preMuteVolumeFraction
        )
        return stepChanged
    }

    fun toggleMute(context: Context): Boolean {
        lastVolumeInteractionMs = SystemClock.elapsedRealtime()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = _state.value
        val currentlyMuted = cur.isMuted || cur.volumeFraction <= 0.005f
        return if (currentlyMuted) {
            val restore = cur.preMuteVolumeFraction.takeIf { it > 0.02f } ?: 0.5f
            val target = (restore * max).roundToInt().coerceIn(1, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            lastAppliedStreamStep = target
            _state.value = cur.copy(
                volumeFraction = restore,
                isMuted = false,
                preMuteVolumeFraction = restore
            )
            false
        } else {
            val saved = cur.volumeFraction.takeIf { it > 0.02f } ?: 0.5f
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            lastAppliedStreamStep = 0
            _state.value = cur.copy(
                volumeFraction = 0f,
                isMuted = true,
                preMuteVolumeFraction = saved
            )
            true
        }
    }

    fun refreshVolumeAndDevice(context: Context, forceVolumeSync: Boolean = false) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val isActive = am.isMusicActive
        val cur = _state.value
        val recentlyTouched = (SystemClock.elapsedRealtime() - lastVolumeInteractionMs) < 2_500L
        val sysVolume = if (forceVolumeSync || !recentlyTouched) readVolumeFraction(am) else cur.volumeFraction
        val sysMuted = if (forceVolumeSync || !recentlyTouched) sysVolume <= 0.005f else cur.isMuted
        if (forceVolumeSync || !recentlyTouched) {
            lastAppliedStreamStep = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
        _state.value = cur.copy(
            isPlaying = if (!cur.hasTrackMetadata) isActive else cur.isPlaying,
            volumeFraction = sysVolume,
            isMuted = sysMuted,
            preMuteVolumeFraction = if (!sysMuted && sysVolume > 0.02f) sysVolume else cur.preMuteVolumeFraction,
            outputDeviceName = resolveOutputDeviceName(am)
        )
    }

    private fun readVolumeFraction(am: AudioManager): Float {
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun resolveOutputDeviceName(am: AudioManager): String {
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        val btName = bt?.productName?.toString()?.takeIf { it.isNotBlank() }
        if (btName != null) return btName
        val wired = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (wired != null) return "Headphones"
        return Build.MODEL ?: "Phone"
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
