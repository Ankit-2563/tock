package com.tock

import androidx.compose.runtime.Immutable
import java.util.Calendar

@Immutable
data class ClockTimeState(
    val hourTens: Int,
    val hourOnes: Int,
    val minuteTens: Int,
    val minuteOnes: Int,
    val period: String? // "AM", "PM", or null in 24-hour mode
)

@Immutable
data class ClockSettingsState(
    val theme: ClockTheme = ClockTheme.NO_DRAMA,
    val use24Hour: Boolean = true,
    val burnInProtection: Boolean = true,
    val lowPower: Boolean = false
)

fun formatClockTime(
    rawHour24: Int,
    minute: Int,
    use24Hour: Boolean
): ClockTimeState {
    val clampedHour = rawHour24.coerceIn(0, 23)
    val clampedMinute = minute.coerceIn(0, 59)

    val displayHour: Int
    val period: String?
    if (use24Hour) {
        displayHour = clampedHour
        period = null
    } else {
        val mod = clampedHour % 12
        displayHour = if (mod == 0) 12 else mod
        period = if (clampedHour >= 12) "PM" else "AM"
    }

    return ClockTimeState(
        hourTens = displayHour / 10,
        hourOnes = displayHour % 10,
        minuteTens = clampedMinute / 10,
        minuteOnes = clampedMinute % 10,
        period = period
    )
}

fun currentClockTimeState(
    use24Hour: Boolean,
    calendar: Calendar = Calendar.getInstance()
): ClockTimeState {
    return formatClockTime(
        rawHour24 = calendar.get(Calendar.HOUR_OF_DAY),
        minute = calendar.get(Calendar.MINUTE),
        use24Hour = use24Hour
    )
}
