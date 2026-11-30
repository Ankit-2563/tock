package com.tock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TimerAlarmRepository {
    private const val PREFS_NAME = "tock_timer_alarm_prefs"

    private const val KEY_TIMER_TOTAL_MS = "timer_total_ms"
    private const val KEY_TIMER_REMAINING_PAUSE_MS = "timer_remaining_pause_ms"
    private const val KEY_TIMER_DEADLINE_MS = "timer_deadline_ms"
    private const val KEY_TIMER_STATUS = "timer_status"

    private const val KEY_ALARM_PRESENT = "alarm_present"
    private const val KEY_ALARM_HOUR = "alarm_hour"
    private const val KEY_ALARM_MINUTE = "alarm_minute"
    private const val KEY_ALARM_SECOND = "alarm_second"
    private const val KEY_ALARM_ENABLED = "alarm_enabled"
    private const val KEY_ALARM_REPEAT_DAYS = "alarm_repeat_days"
    private const val KEY_ALARM_SET_AT_MS = "alarm_set_at_ms"
    private const val KEY_ALARM_NEXT_TRIGGER_MS = "alarm_next_trigger_ms"

    private const val REQ_TIMER = 2001
    private const val REQ_ALARM = 2002

    private val _timerState = MutableStateFlow(TimerState())
    val timerState: StateFlow<TimerState> = _timerState.asStateFlow()

    private val _alarmState = MutableStateFlow<AlarmState?>(null)
    val alarmState: StateFlow<AlarmState?> = _alarmState.asStateFlow()

    private val _systemNextAlarmEpochMs = MutableStateFlow<Long?>(null)
    val systemNextAlarmEpochMs: StateFlow<Long?> = _systemNextAlarmEpochMs.asStateFlow()

    @Volatile
    private var initialized = false

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureLoaded(ctx: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    loadFromPrefs(ctx)
                    initialized = true
                }
            }
        }
        syncWithClock(ctx)
    }

    fun syncWithClock(ctx: Context) {
        val now = System.currentTimeMillis()
        refreshSystemNextAlarm(ctx)
        val currentTimer = _timerState.value
        if (currentTimer.status == TimerStatus.RUNNING && currentTimer.computeRemainingMs(now) <= 0L) {
            markTimerCompleted(ctx)
        }
        val currentAlarm = _alarmState.value
        if (currentAlarm != null && currentAlarm.enabled && currentAlarm.nextTriggerEpochMs <= now) {
            if (currentAlarm.repeatDays.isNotEmpty()) {
                val nextTrigger = calculateNextAlarmOccurrenceMs(
                    hour24 = currentAlarm.hour24,
                    minute = currentAlarm.minute,
                    second = currentAlarm.second,
                    repeatDays = currentAlarm.repeatDays,
                    fromEpochMs = now
                )
                val updated = currentAlarm.copy(setAtEpochMs = now, nextTriggerEpochMs = nextTrigger)
                saveAlarm(ctx, updated)
                scheduleExact(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM, nextTrigger)
            } else {
                val updated = currentAlarm.copy(enabled = false)
                saveAlarm(ctx, updated)
            }
        }
    }

    fun setTimer(ctx: Context, hours: Int, minutes: Int, seconds: Int) {
        val totalMs = ((hours.coerceIn(0, 99) * 3600L) +
            (minutes.coerceIn(0, 59) * 60L) +
            seconds.coerceIn(0, 59)) * 1000L
        if (totalMs <= 0L) return

        val now = System.currentTimeMillis()
        val deadline = now + totalMs
        val next = TimerState(
            totalDurationMs = totalMs,
            remainingAtPauseMs = totalMs,
            deadlineEpochMs = deadline,
            status = TimerStatus.RUNNING
        )
        saveTimer(ctx, next)
        scheduleExact(ctx, TimerAlarmReceiver.ACTION_TIMER_COMPLETE, REQ_TIMER, deadline)
    }

    fun pauseTimer(ctx: Context) {
        val current = _timerState.value
        if (current.status != TimerStatus.RUNNING) return
        val now = System.currentTimeMillis()
        val remaining = current.computeRemainingMs(now)
        val paused = current.copy(
            remainingAtPauseMs = remaining,
            deadlineEpochMs = null,
            status = TimerStatus.PAUSED
        )
        saveTimer(ctx, paused)
        cancelScheduled(ctx, TimerAlarmReceiver.ACTION_TIMER_COMPLETE, REQ_TIMER)
    }

    fun resumeTimer(ctx: Context) {
        val current = _timerState.value
        if (current.status != TimerStatus.PAUSED) return
        val remaining = current.remainingAtPauseMs
        if (remaining <= 0L) {
            markTimerCompleted(ctx)
            return
        }
        val now = System.currentTimeMillis()
        val deadline = now + remaining
        val resumed = current.copy(
            deadlineEpochMs = deadline,
            status = TimerStatus.RUNNING
        )
        saveTimer(ctx, resumed)
        scheduleExact(ctx, TimerAlarmReceiver.ACTION_TIMER_COMPLETE, REQ_TIMER, deadline)
    }

    fun cancelTimer(ctx: Context) {
        cancelScheduled(ctx, TimerAlarmReceiver.ACTION_TIMER_COMPLETE, REQ_TIMER)
        saveTimer(ctx, TimerState())
    }

    fun markTimerCompleted(ctx: Context) {
        val current = _timerState.value
        if (current.status == TimerStatus.IDLE) return
        cancelScheduled(ctx, TimerAlarmReceiver.ACTION_TIMER_COMPLETE, REQ_TIMER)
        saveTimer(
            ctx,
            current.copy(
                remainingAtPauseMs = 0L,
                deadlineEpochMs = null,
                status = TimerStatus.COMPLETED
            )
        )
    }

    fun setAlarm(
        ctx: Context,
        hour24: Int,
        minute: Int,
        second: Int,
        repeatDays: Set<Int>
    ) {
        val now = System.currentTimeMillis()
        val nextTrigger = calculateNextAlarmOccurrenceMs(
            hour24 = hour24,
            minute = minute,
            second = second,
            repeatDays = repeatDays,
            fromEpochMs = now
        )
        val alarm = AlarmState(
            hour24 = hour24.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            second = second.coerceIn(0, 59),
            enabled = true,
            repeatDays = repeatDays,
            setAtEpochMs = now,
            nextTriggerEpochMs = nextTrigger
        )
        saveAlarm(ctx, alarm)
        scheduleExact(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM, nextTrigger)
    }

    fun toggleAlarmEnabled(ctx: Context, enabled: Boolean) {
        val current = _alarmState.value ?: return
        if (enabled) {
            val now = System.currentTimeMillis()
            val nextTrigger = calculateNextAlarmOccurrenceMs(
                hour24 = current.hour24,
                minute = current.minute,
                second = current.second,
                repeatDays = current.repeatDays,
                fromEpochMs = now
            )
            val updated = current.copy(
                enabled = true,
                setAtEpochMs = now,
                nextTriggerEpochMs = nextTrigger
            )
            saveAlarm(ctx, updated)
            scheduleExact(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM, nextTrigger)
        } else {
            cancelScheduled(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM)
            saveAlarm(ctx, current.copy(enabled = false))
        }
    }

    fun deleteAlarm(ctx: Context) {
        cancelScheduled(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM)
        saveAlarm(ctx, null)
    }

    fun onAlarmTriggered(ctx: Context) {
        val current = _alarmState.value ?: return
        val now = System.currentTimeMillis()
        if (current.repeatDays.isNotEmpty()) {
            val nextTrigger = calculateNextAlarmOccurrenceMs(
                hour24 = current.hour24,
                minute = current.minute,
                second = current.second,
                repeatDays = current.repeatDays,
                fromEpochMs = now
            )
            val updated = current.copy(
                enabled = true,
                setAtEpochMs = now,
                nextTriggerEpochMs = nextTrigger
            )
            saveAlarm(ctx, updated)
            scheduleExact(ctx, TimerAlarmReceiver.ACTION_ALARM_TRIGGER, REQ_ALARM, nextTrigger)
        } else {
            saveAlarm(ctx, current.copy(enabled = false))
        }
    }

    private fun loadFromPrefs(ctx: Context) {
        val p = prefs(ctx)
        val statusName = p.getString(KEY_TIMER_STATUS, TimerStatus.IDLE.name) ?: TimerStatus.IDLE.name
        val status = runCatching { TimerStatus.valueOf(statusName) }.getOrDefault(TimerStatus.IDLE)
        val deadlineRaw = p.getLong(KEY_TIMER_DEADLINE_MS, -1L)
        _timerState.value = TimerState(
            totalDurationMs = p.getLong(KEY_TIMER_TOTAL_MS, 0L),
            remainingAtPauseMs = p.getLong(KEY_TIMER_REMAINING_PAUSE_MS, 0L),
            deadlineEpochMs = if (deadlineRaw > 0L) deadlineRaw else null,
            status = status
        )

        if (p.getBoolean(KEY_ALARM_PRESENT, false)) {
            val repeatSet = p.getStringSet(KEY_ALARM_REPEAT_DAYS, emptySet())
                ?.mapNotNull { it.toIntOrNull() }
                ?.toSet()
                ?: emptySet()
            _alarmState.value = AlarmState(
                hour24 = p.getInt(KEY_ALARM_HOUR, 7),
                minute = p.getInt(KEY_ALARM_MINUTE, 0),
                second = p.getInt(KEY_ALARM_SECOND, 0),
                enabled = p.getBoolean(KEY_ALARM_ENABLED, false),
                repeatDays = repeatSet,
                setAtEpochMs = p.getLong(KEY_ALARM_SET_AT_MS, 0L),
                nextTriggerEpochMs = p.getLong(KEY_ALARM_NEXT_TRIGGER_MS, 0L)
            )
        } else {
            _alarmState.value = null
        }
    }

    private fun saveTimer(ctx: Context, state: TimerState) {
        _timerState.value = state
        prefs(ctx).edit()
            .putLong(KEY_TIMER_TOTAL_MS, state.totalDurationMs)
            .putLong(KEY_TIMER_REMAINING_PAUSE_MS, state.remainingAtPauseMs)
            .putLong(KEY_TIMER_DEADLINE_MS, state.deadlineEpochMs ?: -1L)
            .putString(KEY_TIMER_STATUS, state.status.name)
            .apply()
    }

    private fun saveAlarm(ctx: Context, state: AlarmState?) {
        _alarmState.value = state
        val editor = prefs(ctx).edit()
        if (state == null) {
            editor.putBoolean(KEY_ALARM_PRESENT, false)
        } else {
            editor.putBoolean(KEY_ALARM_PRESENT, true)
                .putInt(KEY_ALARM_HOUR, state.hour24)
                .putInt(KEY_ALARM_MINUTE, state.minute)
                .putInt(KEY_ALARM_SECOND, state.second)
                .putBoolean(KEY_ALARM_ENABLED, state.enabled)
                .putStringSet(KEY_ALARM_REPEAT_DAYS, state.repeatDays.map { it.toString() }.toSet())
                .putLong(KEY_ALARM_SET_AT_MS, state.setAtEpochMs)
                .putLong(KEY_ALARM_NEXT_TRIGGER_MS, state.nextTriggerEpochMs)
        }
        editor.apply()
    }

    private fun scheduleExact(ctx: Context, action: String, requestCode: Int, triggerAtMs: Long) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = broadcastIntent(ctx, action, requestCode)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    private fun cancelScheduled(ctx: Context, action: String, requestCode: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(broadcastIntent(ctx, action, requestCode))
    }

    private fun broadcastIntent(ctx: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(ctx.applicationContext, TimerAlarmReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            ctx.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun refreshSystemNextAlarm(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        _systemNextAlarmEpochMs.value = am?.nextAlarmClock?.triggerTime
    }
}
