package com.tock

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.util.Calendar
import kotlin.math.ceil

enum class TimerStatus {
    IDLE,
    RUNNING,
    PAUSED,
    COMPLETED
}

@Immutable
data class TimerState(
    val totalDurationMs: Long = 0L,
    val remainingAtPauseMs: Long = 0L,
    val deadlineEpochMs: Long? = null,
    val status: TimerStatus = TimerStatus.IDLE
) {
    val isConfigured: Boolean
        get() = status != TimerStatus.IDLE && totalDurationMs > 0L

    fun computeRemainingMs(nowEpochMs: Long): Long {
        return when (status) {
            TimerStatus.IDLE -> 0L
            TimerStatus.PAUSED -> remainingAtPauseMs.coerceIn(0L, totalDurationMs)
            TimerStatus.COMPLETED -> 0L
            TimerStatus.RUNNING -> {
                val deadline = deadlineEpochMs ?: return 0L
                (deadline - nowEpochMs).coerceIn(0L, totalDurationMs)
            }
        }
    }

    fun computeProgress(nowEpochMs: Long): Float {
        if (totalDurationMs <= 0L) return 0f
        return (computeRemainingMs(nowEpochMs).toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun toHms(nowEpochMs: Long): Triple<Int, Int, Int> {
        val totalSeconds = ceil(computeRemainingMs(nowEpochMs) / 1000.0).toLong().coerceAtLeast(0L)
        val hours = (totalSeconds / 3600L).toInt().coerceIn(0, 99)
        val minutes = ((totalSeconds % 3600L) / 60L).toInt()
        val seconds = (totalSeconds % 60L).toInt()
        return Triple(hours, minutes, seconds)
    }
}

@Immutable
data class AlarmState(
    val hour24: Int,
    val minute: Int,
    val second: Int = 0,
    val enabled: Boolean = true,
    val repeatDays: Set<Int> = emptySet(),
    val setAtEpochMs: Long = 0L,
    val nextTriggerEpochMs: Long = 0L
) {
    fun computeProgress(nowEpochMs: Long): Float {
        if (!enabled || nextTriggerEpochMs <= setAtEpochMs) return 0f
        val totalSpan = (nextTriggerEpochMs - setAtEpochMs).toFloat()
        val remaining = (nextTriggerEpochMs - nowEpochMs).coerceAtLeast(0L).toFloat()
        return (remaining / totalSpan).coerceIn(0f, 1f)
    }
}

fun calculateNextAlarmOccurrenceMs(
    hour24: Int,
    minute: Int,
    second: Int,
    repeatDays: Set<Int>,
    fromEpochMs: Long
): Long {
    val candidate = Calendar.getInstance().apply {
        timeInMillis = fromEpochMs
        set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, second.coerceIn(0, 59))
        set(Calendar.MILLISECOND, 0)
    }

    if (repeatDays.isEmpty()) {
        if (candidate.timeInMillis <= fromEpochMs) {
            candidate.add(Calendar.DAY_OF_YEAR, 1)
        }
        return candidate.timeInMillis
    }

    for (offset in 0..7) {
        val check = (candidate.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, offset)
        }
        val dow = check.get(Calendar.DAY_OF_WEEK)
        if (repeatDays.contains(dow) && check.timeInMillis > fromEpochMs) {
            return check.timeInMillis
        }
    }

    // Fallback: next week same day
    candidate.add(Calendar.DAY_OF_YEAR, 7)
    return candidate.timeInMillis
}

/**
 * Smooth 4-color progress interpolation:
 * 100%..75% -> Green (#34C759)
 * 75%..50%  -> Yellow (#FFCC00)
 * 50%..25%  -> Orange (#FF9500)
 * 25%..0%   -> Red (#FF3B30)
 */
fun progressColorForRatio(ratio: Float): Color {
    val r = ratio.coerceIn(0f, 1f)
    val blendBand = 0.06f
    return when {
        r > 0.75f + blendBand -> TockColors.SystemGreen
        r > 0.75f - blendBand -> {
            val t = ((0.75f + blendBand - r) / (blendBand * 2f)).coerceIn(0f, 1f)
            lerp(TockColors.SystemGreen, TockColors.SystemYellow, t)
        }
        r > 0.50f + blendBand -> TockColors.SystemYellow
        r > 0.50f - blendBand -> {
            val t = ((0.50f + blendBand - r) / (blendBand * 2f)).coerceIn(0f, 1f)
            lerp(TockColors.SystemYellow, TockColors.SystemOrange, t)
        }
        r > 0.25f + blendBand -> TockColors.SystemOrange
        r > 0.25f - blendBand -> {
            val t = ((0.25f + blendBand - r) / (blendBand * 2f)).coerceIn(0f, 1f)
            lerp(TockColors.SystemOrange, TockColors.SystemRed, t)
        }
        else -> TockColors.SystemRed
    }
}
