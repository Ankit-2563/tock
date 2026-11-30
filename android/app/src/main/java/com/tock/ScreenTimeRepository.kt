package com.tock

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScreenTimePeriod(val label: String) {
    TODAY("Today"),
    WEEK("Week"),
    MONTH("Month")
}

@Immutable
data class ScreenTimeData(
    val totalMinutes: Long,
    val deltaPercent: Int?, // positive = more time saved than yesterday, negative = less
    val bars: List<Float>,  // normalized 0f..1f heights (0f = no bar drawn)
    val axisLabels: List<String>
)

/**
 * Tracks time spent away from phone distractions while Tock clock/StandBy is active.
 * Persists hourly buckets in SharedPreferences with zero special permissions required.
 */
object ScreenTimeRepository {
    private const val PREFS_NAME = "tock_focus_stats"
    private val hourKeyFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)

    @Volatile
    private var activeSessionStartMs: Long? = null

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun startSession(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        if (activeSessionStartMs == null) {
            activeSessionStartMs = nowMs
        }
    }

    fun endSession(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        val start = activeSessionStartMs ?: return
        activeSessionStartMs = null
        if (nowMs > start) {
            recordInterval(ctx, start, nowMs)
        }
    }

    fun flushActiveSession(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        val start = activeSessionStartMs ?: return
        if (nowMs > start) {
            recordInterval(ctx, start, nowMs)
            activeSessionStartMs = nowMs
        }
    }

    internal fun recordInterval(ctx: Context, startMs: Long, endMs: Long) {
        if (endMs <= startMs) return
        val p = prefs(ctx)
        val editor = p.edit()
        var cursor = startMs

        val cal = Calendar.getInstance()
        while (cursor < endMs) {
            cal.timeInMillis = cursor
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.add(Calendar.HOUR_OF_DAY, 1)
            val nextHourBoundary = cal.timeInMillis
            val sliceEnd = min(endMs, nextHourBoundary)
            val sliceMs = (sliceEnd - cursor).coerceAtLeast(0L)

            val key = hourKeyFmt.format(Date(cursor))
            val prev = p.getLong(key, 0L)
            editor.putLong(key, prev + sliceMs)
            cursor = sliceEnd
        }
        editor.apply()
    }

    fun loadScreenTime(ctx: Context, period: ScreenTimePeriod): ScreenTimeData {
        flushActiveSession(ctx)
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        return when (period) {
            ScreenTimePeriod.TODAY -> loadToday(p, now)
            ScreenTimePeriod.WEEK -> loadMultiDay(p, now, days = 7)
            ScreenTimePeriod.MONTH -> loadMultiDay(p, now, days = 30)
        }
    }

    private fun loadToday(p: SharedPreferences, now: Long): ScreenTimeData {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val hourlyMs = LongArray(24)
        for (h in 0 until 24) {
            val key = hourKeyFmt.format(Date(cal.timeInMillis))
            hourlyMs[h] = p.getLong(key, 0L)
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }

        // Yesterday total for comparison
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, -1)

        var yesterdayTotalMs = 0L
        for (h in 0 until 24) {
            val key = hourKeyFmt.format(Date(cal.timeInMillis))
            yesterdayTotalMs += p.getLong(key, 0L)
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }

        val todayTotalMs = hourlyMs.sum()
        val deltaPercent = if (yesterdayTotalMs > 0L) {
            (((todayTotalMs - yesterdayTotalMs).toDouble() / yesterdayTotalMs.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }

        val maxVal = hourlyMs.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val bars = hourlyMs.map { ms ->
            if (ms <= 0L) 0f else (ms.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f)
        }

        return ScreenTimeData(
            totalMinutes = todayTotalMs / 60_000L,
            deltaPercent = deltaPercent,
            bars = bars,
            axisLabels = defaultAxisLabels(ScreenTimePeriod.TODAY)
        )
    }

    private fun loadMultiDay(p: SharedPreferences, now: Long, days: Int): ScreenTimeData {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -(days - 1))
        }

        val dailyMs = LongArray(days)
        val labels = mutableListOf<String>()
        val dayFmt = SimpleDateFormat(if (days == 7) "EEE" else "d", Locale.getDefault())

        for (i in 0 until days) {
            if (days == 7 || i % 7 == 0 || i == days - 1) {
                labels.add(dayFmt.format(Date(cal.timeInMillis)))
            }
            var daySum = 0L
            for (h in 0 until 24) {
                val key = hourKeyFmt.format(Date(cal.timeInMillis))
                daySum += p.getLong(key, 0L)
                cal.add(Calendar.HOUR_OF_DAY, 1)
            }
            dailyMs[i] = daySum
        }

        val maxVal = dailyMs.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val bars = dailyMs.map { ms ->
            if (ms <= 0L) 0f else (ms.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f)
        }

        return ScreenTimeData(
            totalMinutes = dailyMs.sum() / 60_000L,
            deltaPercent = null,
            bars = bars,
            axisLabels = labels
        )
    }

    private fun defaultAxisLabels(period: ScreenTimePeriod): List<String> = when (period) {
        ScreenTimePeriod.TODAY -> listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM")
        ScreenTimePeriod.WEEK -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        ScreenTimePeriod.MONTH -> listOf("1", "8", "15", "22", "30")
    }
}

fun formatScreenTimeDuration(totalMinutes: Long): String {
    val mins = totalMinutes.coerceAtLeast(0L)
    val hours = mins / 60L
    val remMins = mins % 60L
    return if (hours > 0L) "${hours}h ${remMins}m" else "${remMins}m"
}
