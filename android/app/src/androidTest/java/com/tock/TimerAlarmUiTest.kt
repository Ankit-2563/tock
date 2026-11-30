package com.tock

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimerAlarmUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun settingScreen_switchesModesPreservesDraftsAndConfirms() {
        var confirmedTimer: Triple<Int, Int, Int>? = null
        var confirmedAlarm: Triple<Int, Int, Int>? = null

        composeTestRule.setContent {
            TimerAlarmSettingScreen(
                initialMode = SettingMode.TIMER,
                initialTimerHms = Triple(0, 10, 30),
                initialAlarmHms = Triple(7, 15, 0),
                initialRepeatDays = emptySet(),
                onConfirmTimer = { h, m, s -> confirmedTimer = Triple(h, m, s) },
                onConfirmAlarm = { h, m, s, _ -> confirmedAlarm = Triple(h, m, s) },
                onBack = {}
            )
        }

        // Scroll minute ones digit wheel in Timer mode
        composeTestRule.onNodeWithText("Set Timer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("minutes_ones_wheel").performTouchInput { swipeUp() }
        composeTestRule.waitForIdle()

        // Switch to Alarm mode -> preserves independent Alarm draft (07:15:00)
        composeTestRule.onNodeWithTag("mode_segment_alarm").performClick()
        composeTestRule.onNodeWithText("Set Alarm").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hours_ones_wheel").assertContentDescriptionEquals("7")
        composeTestRule.onNodeWithTag("minutes_ones_wheel").assertContentDescriptionEquals("5")

        // Switch back to Timer mode and confirm
        composeTestRule.onNodeWithTag("mode_segment_timer").performClick()
        composeTestRule.onNodeWithTag("setting_confirm_button").performClick()
        assertTrue(confirmedTimer != null)
        assertEquals(null, confirmedAlarm)
    }

    @Test
    fun activeTimerScreen_supportsPauseCancelAndDoubleTapEdit() {
        var paused = false
        var cancelled = false
        var openedEditor = false

        val runningTimer = TimerState(
            totalDurationMs = 60_000L,
            remainingAtPauseMs = 60_000L,
            deadlineEpochMs = System.currentTimeMillis() + 60_000L,
            status = TimerStatus.RUNNING
        )

        composeTestRule.setContent {
            ActiveTimerScreen(
                timerState = runningTimer,
                use24Hour = true,
                onPause = { paused = true },
                onResume = {},
                onCancel = { cancelled = true },
                onOpenEditor = { openedEditor = true },
                onTimerCompleted = {}
            )
        }

        composeTestRule.onNodeWithTag("active_timer_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("progress_border_box").assertIsDisplayed()

        // Double tap opens editor without pausing or cancelling
        composeTestRule.onNodeWithTag("progress_border_box").performTouchInput { doubleClick() }
        assertTrue(openedEditor)
        assertEquals(false, paused)
        assertEquals(false, cancelled)

        composeTestRule.onNodeWithTag("timer_pause_resume_button").performClick()
        assertTrue(paused)

        composeTestRule.onNodeWithTag("timer_cancel_button").performClick()
        assertTrue(cancelled)
    }

    @Test
    fun activeAlarmScreen_supportsToggleDeleteAndDoubleTapEdit() {
        var toggledTo: Boolean? = null
        var deleted = false
        var openedEditor = false

        val alarm = AlarmState(
            hour24 = 7,
            minute = 30,
            second = 0,
            enabled = true,
            repeatDays = emptySet(),
            setAtEpochMs = System.currentTimeMillis() - 60_000L,
            nextTriggerEpochMs = System.currentTimeMillis() + 3600_000L
        )

        composeTestRule.setContent {
            ActiveAlarmScreen(
                alarmState = alarm,
                use24Hour = false,
                onToggleEnabled = { toggledTo = it },
                onDeleteAlarm = { deleted = true },
                onOpenEditor = { openedEditor = true }
            )
        }

        composeTestRule.onNodeWithTag("active_alarm_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("progress_border_box").performTouchInput { doubleClick() }
        assertTrue(openedEditor)

        composeTestRule.onNodeWithTag("alarm_toggle_button").performClick()
        assertEquals(false, toggledTo)

        composeTestRule.onNodeWithTag("alarm_delete_button").performClick()
        assertTrue(deleted)
    }
}
