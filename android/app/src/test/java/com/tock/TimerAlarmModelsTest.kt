package com.tock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TimerAlarmModelsTest {

    @Test
    fun timerState_progressAndRemaining_followDeadlineAndPause() {
        val total = 100_000L
        val running = TimerState(
            totalDurationMs = total,
            remainingAtPauseMs = total,
            deadlineEpochMs = 200_000L,
            status = TimerStatus.RUNNING
        )
        assertEquals(75_000L, running.computeRemainingMs(125_000L))
        assertEquals(0.75f, running.computeProgress(125_000L), 0.001f)
        assertEquals(0L, running.computeRemainingMs(250_000L))

        val paused = TimerState(
            totalDurationMs = total,
            remainingAtPauseMs = 40_000L,
            deadlineEpochMs = null,
            status = TimerStatus.PAUSED
        )
        assertEquals(40_000L, paused.computeRemainingMs(999_999L))
        assertEquals(0.40f, paused.computeProgress(999_999L), 0.001f)
    }

    @Test
    fun progressColorForRatio_matchesFourThresholds() {
        assertEquals(TockColors.SystemGreen, progressColorForRatio(1.0f))
        assertEquals(TockColors.SystemYellow, progressColorForRatio(0.62f))
        assertEquals(TockColors.SystemOrange, progressColorForRatio(0.38f))
        assertEquals(TockColors.SystemRed, progressColorForRatio(0.10f))
        assertEquals(TockColors.SystemRed, progressColorForRatio(0.0f))
    }

    @Test
    fun calculateNextAlarmOccurrenceMs_handlesSameDayNextDayAndRepeatDays() {
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // Future today (12:30)
        val sameDay = calculateNextAlarmOccurrenceMs(12, 30, 0, emptySet(), base)
        val sameCal = Calendar.getInstance().apply { timeInMillis = sameDay }
        assertEquals(1, sameCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(12, sameCal.get(Calendar.HOUR_OF_DAY))

        // Past today (08:00) -> tomorrow (Dec 2)
        val nextDay = calculateNextAlarmOccurrenceMs(8, 0, 0, emptySet(), base)
        val nextCal = Calendar.getInstance().apply { timeInMillis = nextDay }
        assertEquals(2, nextCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, nextCal.get(Calendar.HOUR_OF_DAY))

        // Repeating on Thursday (Dec 3, 2026 is Thursday)
        val repeat = calculateNextAlarmOccurrenceMs(
            hour24 = 9,
            minute = 0,
            second = 0,
            repeatDays = setOf(Calendar.THURSDAY),
            fromEpochMs = base
        )
        val repeatCal = Calendar.getInstance().apply { timeInMillis = repeat }
        assertEquals(Calendar.THURSDAY, repeatCal.get(Calendar.DAY_OF_WEEK))
        assertTrue(repeat > base)
    }
}
