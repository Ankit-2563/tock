package com.tock

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoDramaClockFaceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun noDramaClockFace_rendersTimeAndAmPmWithCustomFont() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val fontFamily = loadNoDramaFontFamily(assets)

        composeTestRule.setContent {
            NoDramaClockFace(
                timeState = formatClockTime(rawHour24 = 0, minute = 2, use24Hour = false),
                fontFamily = fontFamily
            )
        }

        composeTestRule.onNodeWithTag("no_drama_clock_face").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("12:02 AM").assertIsDisplayed()
        composeTestRule.onNodeWithTag("no_drama_period").assertIsDisplayed()
        composeTestRule.onNodeWithText("AM").assertIsDisplayed()
    }

    @Test
    fun noDramaClockFace_odometerRollTransitions_keepFixedHorizontalBounds() {
        var timeState by mutableStateOf(formatClockTime(rawHour24 = 2, minute = 15, use24Hour = false))

        composeTestRule.setContent {
            NoDramaClockFace(timeState = timeState, animateDigits = true)
        }

        val initialBounds: DpRect = composeTestRule
            .onNodeWithTag("rolling_time_display")
            .getUnclippedBoundsInRoot()
        val initialHourOnesBounds = composeTestRule
            .onNodeWithTag("digit_hour_ones")
            .getUnclippedBoundsInRoot()

        val transitions = listOf(
            formatClockTime(2, 16, false),  // 02:15 -> 02:16 (only last digit)
            formatClockTime(2, 19, false),
            formatClockTime(2, 20, false),  // 02:19 -> 02:20
            formatClockTime(2, 59, false),
            formatClockTime(3, 0, false),   // 02:59 -> 03:00
            formatClockTime(9, 59, false),
            formatClockTime(10, 0, false),  // 09:59 -> 10:00
            formatClockTime(11, 59, false),
            formatClockTime(12, 0, false),  // 11:59 AM -> 12:00 PM
            formatClockTime(23, 59, false),
            formatClockTime(0, 0, false)    // 11:59 PM -> 12:00 AM
        )

        for (next in transitions) {
            timeState = next
            composeTestRule.waitForIdle()
            val currentBounds = composeTestRule
                .onNodeWithTag("rolling_time_display")
                .getUnclippedBoundsInRoot()
            val currentHourOnesBounds = composeTestRule
                .onNodeWithTag("digit_hour_ones")
                .getUnclippedBoundsInRoot()

            assertEquals(initialBounds.left, currentBounds.left)
            assertEquals(initialBounds.right, currentBounds.right)
            assertEquals(initialHourOnesBounds.left, currentHourOnesBounds.left)
            assertEquals(initialHourOnesBounds.right, currentHourOnesBounds.right)
        }
    }

    @Test
    fun noDramaClockFace_updatesPeriodAndHidesIn24HourMode() {
        var use24Hour by mutableStateOf(false)
        var hour by mutableStateOf(12)
        var minute by mutableStateOf(2)

        composeTestRule.setContent {
            NoDramaClockFace(
                timeState = formatClockTime(rawHour24 = hour, minute = minute, use24Hour = use24Hour)
            )
        }

        composeTestRule.onNodeWithText("PM").assertIsDisplayed()

        // Minute update
        minute = 3
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("12:03 PM").assertIsDisplayed()

        // Switch to 24-hour mode
        use24Hour = true
        hour = 20
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("20:03").assertIsDisplayed()
        composeTestRule.onNodeWithTag("no_drama_period").assertDoesNotExist()
    }

    @Test
    fun noDramaClockFace_foregroundSnapDoesNotReplayAnimation() {
        var timeState by mutableStateOf(formatClockTime(rawHour24 = 2, minute = 10, use24Hour = false))
        var animate by mutableStateOf(true)

        composeTestRule.setContent {
            NoDramaClockFace(timeState = timeState, animateDigits = animate)
        }

        animate = false
        timeState = formatClockTime(rawHour24 = 4, minute = 45, use24Hour = false)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("04:45 AM").assertIsDisplayed()
    }

    @Test
    fun noDramaClockFace_doesNotClipOnCompactScreenSize() {
        composeTestRule.setContent {
            Box(modifier = Modifier.size(width = 360.dp, height = 180.dp)) {
                NoDramaClockFace(
                    timeState = formatClockTime(rawHour24 = 0, minute = 2, use24Hour = false)
                )
            }
        }

        composeTestRule.onNodeWithTag("no_drama_clock_face").assertIsDisplayed()
        composeTestRule.onNodeWithText("AM").assertIsDisplayed()
    }

    @Test
    fun tockClockScreen_doubleTapOpensTimerAlarmSettingScreen() {
        composeTestRule.setContent {
            TockClockScreen(
                settings = ClockSettingsState(theme = ClockTheme.NO_DRAMA)
            )
        }

        composeTestRule.onNodeWithTag("no_drama_clock_face").assertIsDisplayed()
        composeTestRule.onNodeWithTag("no_drama_clock_face").performTouchInput { doubleClick() }
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("timer_alarm_setting_screen").assertIsDisplayed()
    }
}
