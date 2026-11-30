package com.tock

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log

object TockAudioPlayer {
    private const val TAG = "TockAudioPlayer"
    private var soundPool: SoundPool? = null
    private var tickSoundId = 0
    private var hourSoundId = 0
    @Volatile private var isTickLoaded = false
    @Volatile private var isHourLoaded = false

    fun init(context: Context) {
        if (soundPool != null) return
        try {
            val appContext = context.applicationContext
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            soundPool = SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(audioAttributes)
                .build().apply {
                    setOnLoadCompleteListener { _, sampleId, status ->
                        if (status == 0) {
                            if (sampleId == tickSoundId) isTickLoaded = true
                            if (sampleId == hourSoundId) isHourLoaded = true
                            Log.d(TAG, "SoundPool sample loaded: $sampleId")
                        }
                    }
                }

            val afdTick = appContext.assets.openFd("audio/tock_minute_tick.wav")
            tickSoundId = soundPool?.load(afdTick, 1) ?: 0
            val afdHour = appContext.assets.openFd("audio/tock_hour_tick.wav")
            hourSoundId = soundPool?.load(afdHour, 1) ?: 0
        } catch (e: Exception) {
            Log.e(TAG, "Failed to init SoundPool", e)
        }
    }

    /** Crisp mechanical ratchet click when scrolling timer/alarm digit wheels. */
    fun playRatchetTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)
        val pool = soundPool
        if (pool != null && tickSoundId != 0 && isTickLoaded) {
            try {
                pool.play(tickSoundId, 0.65f, 0.65f, 2, 0, 1.28f)
            } catch (_: Exception) {}
        }
    }

    /** Subtle tick on each second of an active running timer. */
    fun playTimerTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)
        val pool = soundPool
        if (pool != null && tickSoundId != 0 && isTickLoaded) {
            try {
                pool.play(tickSoundId, 0.42f, 0.42f, 1, 0, 1.0f)
            } catch (_: Exception) {}
        }
    }

    /** Plays gentle, acoustic ambient clock tick when a minute passes. */
    fun playMinuteTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)

        var played = false
        val pool = soundPool
        if (pool != null && tickSoundId != 0 && isTickLoaded) {
            try {
                val streamId = pool.play(tickSoundId, 0.48f, 0.48f, 1, 0, 1.0f)
                if (streamId != 0) played = true
            } catch (_: Exception) {}
        }

        if (!played) {
            try {
                val afd = appContext.assets.openFd("audio/tock_minute_tick.wav")
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    setVolume(0.48f, 0.48f)
                    prepare()
                    setOnCompletionListener { mp ->
                        try { mp.release() } catch (_: Exception) {}
                    }
                    start()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Fallback minute tick playback failed", e)
            }
        }
    }

    /** Alias for heavy mechanical resonant clock chime when an hour or timer/alarm completes. */
    fun playHourChime(context: Context) = playHourTick(context)

    /** Plays heavy mechanical resonant clock tick when an hour elapses. */
    fun playHourTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)

        var played = false
        val pool = soundPool
        if (pool != null && hourSoundId != 0 && isHourLoaded) {
            try {
                val streamId = pool.play(hourSoundId, 0.52f, 0.52f, 1, 0, 1.0f)
                if (streamId != 0) played = true
            } catch (_: Exception) {}
        }

        if (!played) {
            try {
                val afd = appContext.assets.openFd("audio/tock_hour_tick.wav")
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    setVolume(0.52f, 0.52f)
                    prepare()
                    setOnCompletionListener { mp ->
                        try { mp.release() } catch (_: Exception) {}
                    }
                    start()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Fallback hour tick playback failed", e)
            }
        }
    }

    fun release() {
        try {
            soundPool?.release()
            soundPool = null
            isTickLoaded = false
            isHourLoaded = false
            tickSoundId = 0
            hourSoundId = 0
        } catch (_: Exception) {}
    }
}
