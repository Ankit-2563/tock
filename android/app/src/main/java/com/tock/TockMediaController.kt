package com.tock

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class TockMediaListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        TockMediaRepository.refresh(applicationContext)
    }
}

data class MediaUiState(
    val hasPermission: Boolean = false,
    val hasActiveSession: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "Not Playing",
    val artist: String = "Open Spotify or a music app",
    val packageName: String = "",
    val albumArt: ImageBitmap? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val lastPositionUpdateMs: Long = 0L,
    val volumeFraction: Float = 0.7f,
    val outputDeviceName: String = Build.MODEL ?: "Phone"
) {
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || lastPositionUpdateMs <= 0L) return positionMs.coerceAtLeast(0L)
        val delta = ((nowElapsedMs - lastPositionUpdateMs) * playbackSpeed).toLong()
        val est = (positionMs + delta).coerceAtLeast(0L)
        return if (durationMs > 0L) est.coerceAtMost(durationMs) else est
    }
}

object TockMediaRepository {
    private val _state = MutableStateFlow(MediaUiState())
    val state: StateFlow<MediaUiState> = _state.asStateFlow()

    private var activeController: MediaController? = null
    private var listenerRegistered = false
    private var lastArtBitmap: Bitmap? = null
    private var lastArtImageBitmap: ImageBitmap? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            syncFromController(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            syncFromController(activeController)
        }

        override fun onSessionDestroyed() {
            activeController = null
            syncFromController(null)
        }
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        val cn = ComponentName(context, TockMediaListenerService::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        return flat.split(':').any { ComponentName.unflattenFromString(it) == cn }
    }

    fun openNotificationAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openOutputSwitcher(context: Context) {
        val bluetoothIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(bluetoothIntent) }
    }

    fun refresh(context: Context) {
        val appCtx = context.applicationContext
        val granted = isNotificationAccessGranted(appCtx)
        val outputName = resolveOutputDeviceName(appCtx)
        val vol = readVolumeFraction(appCtx)

        if (!granted) {
            _state.value = _state.value.copy(
                hasPermission = false,
                volumeFraction = vol,
                outputDeviceName = outputName
            )
            return
        }

        try {
            val msm = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(appCtx, TockMediaListenerService::class.java)
            if (!listenerRegistered) {
                msm.addOnActiveSessionsChangedListener({ controllers ->
                    pickBestController(controllers, appCtx)
                }, cn)
                listenerRegistered = true
            }
            val controllers = msm.getActiveSessions(cn)
            pickBestController(controllers, appCtx)
        } catch (_: SecurityException) {
            _state.value = _state.value.copy(
                hasPermission = false,
                volumeFraction = vol,
                outputDeviceName = outputName
            )
        }
    }

    private fun pickBestController(controllers: List<MediaController>?, context: Context) {
        val best = controllers?.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers?.firstOrNull()

        if (best?.sessionToken != activeController?.sessionToken) {
            activeController?.unregisterCallback(controllerCallback)
            activeController = best
            activeController?.registerCallback(controllerCallback)
        }

        syncFromController(best, context)
    }

    private fun syncFromController(controller: MediaController?, context: Context? = null) {
        val current = _state.value
        val outputName = context?.let { resolveOutputDeviceName(it) } ?: current.outputDeviceName
        val vol = context?.let { readVolumeFraction(it) } ?: current.volumeFraction

        if (controller == null) {
            _state.value = MediaUiState(
                hasPermission = true,
                hasActiveSession = false,
                volumeFraction = vol,
                outputDeviceName = outputName
            )
            return
        }

        val meta = controller.metadata
        val pb = controller.playbackState
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING

        val rawBmp = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val artImage = if (rawBmp != null) {
            if (rawBmp !== lastArtBitmap) {
                lastArtBitmap = rawBmp
                lastArtImageBitmap = rawBmp.asImageBitmap()
            }
            lastArtImageBitmap
        } else {
            lastArtBitmap = null
            lastArtImageBitmap = null
            null
        }

        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: "Not Playing"
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
            ?: ""
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)

        _state.value = MediaUiState(
            hasPermission = true,
            hasActiveSession = true,
            isPlaying = isPlaying,
            title = title,
            artist = artist,
            packageName = controller.packageName ?: "",
            albumArt = artImage,
            positionMs = (pb?.position ?: 0L).coerceAtLeast(0L),
            durationMs = duration,
            playbackSpeed = pb?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            lastPositionUpdateMs = pb?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            volumeFraction = vol,
            outputDeviceName = outputName
        )
    }

    fun togglePlayPause(context: Context) {
        val ctrl = activeController
        if (ctrl != null) {
            if (_state.value.isPlaying) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
        } else {
            dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skipNext(context: Context) {
        val ctrl = activeController
        if (ctrl != null) {
            ctrl.transportControls.skipToNext()
        } else {
            dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    fun skipPrevious(context: Context) {
        val ctrl = activeController
        if (ctrl != null) {
            ctrl.transportControls.skipToPrevious()
        } else {
            dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    fun seekTo(positionMs: Long) {
        activeController?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun setVolumeFraction(context: Context, fraction: Float) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * max).toInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        _state.value = _state.value.copy(volumeFraction = fraction.coerceIn(0f, 1f))
    }

    fun refreshVolumeAndDevice(context: Context) {
        _state.value = _state.value.copy(
            volumeFraction = readVolumeFraction(context),
            outputDeviceName = resolveOutputDeviceName(context)
        )
    }

    private fun readVolumeFraction(context: Context): Float {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun resolveOutputDeviceName(context: Context): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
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
