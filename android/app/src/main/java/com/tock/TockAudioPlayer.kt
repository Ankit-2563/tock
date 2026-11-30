package com.tock

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.util.Log

object TockAudioPlayer {
    private const val TAG = "TockAudioPlayer"
    private var soundPool: SoundPool? = null
    private var tickSoundId = 0
    private var hourSoundId = 0
    @Volatile private var isTickLoaded = false
    @Volatile private var isHourLoaded = false

    fun init(context: Context) {
        if (soundPool != null && tickSoundId != 0 && hourSoundId != 0) return
        try {
            val appContext = context.applicationContext
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            soundPool?.release()
            isTickLoaded = false
            isHourLoaded = false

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

            tickSoundId = soundPool?.load(appContext, R.raw.tick_minute, 1) ?: 0
            hourSoundId = soundPool?.load(appContext, R.raw.chime_hour, 1) ?: 0
        } catch (e: Exception) {
            Log.e(TAG, "Failed to init SoundPool", e)
        }
    }

    private fun playRawFallback(appContext: Context, resId: Int, volume: Float) {
        try {
            MediaPlayer.create(appContext, resId)?.apply {
                setVolume(volume, volume)
                setOnCompletionListener { mp ->
                    try { mp.release() } catch (_: Exception) {}
                }
                start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Fallback raw playback failed", e)
        }
    }

    /** Crisp mechanical ratchet click when scrolling timer/alarm digit wheels. */
    fun playRatchetTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)
        val pool = soundPool
        var played = false
        if (pool != null && tickSoundId != 0 && isTickLoaded) {
            try {
                played = pool.play(tickSoundId, 0.72f, 0.72f, 2, 0, 1.28f) != 0
            } catch (_: Exception) {}
        }
        if (!played) {
            playRawFallback(appContext, R.raw.tick_minute, 0.72f)
        }
    }

    /** Subtle tick on each second of an active running timer. */
    fun playTimerTick(context: Context) {
        if (!TockPreferences.isSoundEnabled(context)) return
        val appContext = context.applicationContext
        init(appContext)
        val pool = soundPool
        var played = false
        if (pool != null && tickSoundId != 0 && isTickLoaded) {
            try {
                played = pool.play(tickSoundId, 0.50f, 0.50f, 1, 0, 1.0f) != 0
            } catch (_: Exception) {}
        }
        if (!played) {
            playRawFallback(appContext, R.raw.tick_minute, 0.50f)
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
                played = pool.play(tickSoundId, 0.55f, 0.55f, 1, 0, 1.0f) != 0
            } catch (_: Exception) {}
        }
        if (!played) {
            playRawFallback(appContext, R.raw.tick_minute, 0.55f)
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
                played = pool.play(hourSoundId, 0.65f, 0.65f, 1, 0, 1.0f) != 0
            } catch (_: Exception) {}
        }
        if (!played) {
            playRawFallback(appContext, R.raw.chime_hour, 0.65f)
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
