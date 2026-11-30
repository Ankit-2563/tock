package com.tock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClockUiStateTest {

    @Test
    fun formatClockTime_12HourMorning_formatsMidnightAndMorningCorrectly() {
        val midnight = formatClockTime(rawHour24 = 0, minute = 2, use24Hour = false)
        assertEquals(1, midnight.hourTens)
        assertEquals(2, midnight.hourOnes)
        assertEquals(0, midnight.minuteTens)
        assertEquals(2, midnight.minuteOnes)
        assertEquals("AM", midnight.period)

        val morning = formatClockTime(rawHour24 = 9, minute = 45, use24Hour = false)
        assertEquals(0, morning.hourTens)
        assertEquals(9, morning.hourOnes)
        assertEquals(4, morning.minuteTens)
        assertEquals(5, morning.minuteOnes)
        assertEquals("AM", morning.period)
    }

    @Test
    fun formatClockTime_12HourAfternoon_formatsNoonAndEveningCorrectly() {
        val noon = formatClockTime(rawHour24 = 12, minute = 2, use24Hour = false)
        assertEquals(1, noon.hourTens)
        assertEquals(2, noon.hourOnes)
        assertEquals(0, noon.minuteTens)
        assertEquals(2, noon.minuteOnes)
        assertEquals("PM", noon.period)

        val evening = formatClockTime(rawHour24 = 20, minute = 5, use24Hour = false)
        assertEquals(0, evening.hourTens)
        assertEquals(8, evening.hourOnes)
        assertEquals(0, evening.minuteTens)
        assertEquals(5, evening.minuteOnes)
        assertEquals("PM", evening.period)
    }

    @Test
    fun formatClockTime_rolloverTransitions_produceExactDigitsAndPeriod() {
        // 11:59 AM -> 12:00 PM
        val beforeNoon = formatClockTime(rawHour24 = 11, minute = 59, use24Hour = false)
        assertEquals(ClockTimeState(1, 1, 5, 9, "AM"), beforeNoon)
        val atNoon = formatClockTime(rawHour24 = 12, minute = 0, use24Hour = false)
        assertEquals(ClockTimeState(1, 2, 0, 0, "PM"), atNoon)

        // 11:59 PM -> 12:00 AM
        val beforeMidnight = formatClockTime(rawHour24 = 23, minute = 59, use24Hour = false)
        assertEquals(ClockTimeState(1, 1, 5, 9, "PM"), beforeMidnight)
        val atMidnight = formatClockTime(rawHour24 = 0, minute = 0, use24Hour = false)
        assertEquals(ClockTimeState(1, 2, 0, 0, "AM"), atMidnight)
    }

    @Test
    fun formatClockTime_24HourMode_hidesPeriodAndPreserves24HourDigits() {
        val state = formatClockTime(rawHour24 = 20, minute = 2, use24Hour = true)
        assertEquals(2, state.hourTens)
        assertEquals(0, state.hourOnes)
        assertEquals(0, state.minuteTens)
        assertEquals(2, state.minuteOnes)
        assertNull(state.period)
    }

    @Test
    fun clockTheme_onlyNoDramaExistsAndAlwaysResolvesToNoDrama() {
        assertEquals(1, ClockTheme.entries.size)
        assertEquals(ClockTheme.NO_DRAMA, ClockTheme.entries.first())
        assertEquals(ClockTheme.NO_DRAMA, ClockTheme.byId("no_drama"))
        assertEquals(ClockTheme.NO_DRAMA, ClockTheme.byId("default"))
        assertEquals(ClockTheme.NO_DRAMA, ClockTheme.byId("unknown_theme"))
    }
}
