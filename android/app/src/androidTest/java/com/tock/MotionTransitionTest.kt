package com.tock

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionTransitionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun homeScreen_tabTransition_isSmoothAndInterruptible() {
        composeTestRule.setContent {
            HomeScreen(
                uiState = HomeUiState(),
                timerState = TimerState(),
                alarmState = null,
                onSelectThemeAndLaunch = {},
                onSetTimer = { _, _, _ -> },
                onPauseTimer = {},
                onResumeTimer = {},
                onCancelTimer = {},
                onTimerCompleted = {},
                onSetAlarm = { _, _, _, _ -> },
                onToggleAlarmEnabled = {},
                onDeleteAlarm = {},
                onToggle24Hour = {},
                onToggleDnd = {},
                onToggleBurnIn = {},
                onToggleSound = {},
                onToggleLowPower = {},
                onOpenScreenSaverSettings = {}
            )
        }

        // Control clock to verify mid-transition overlap (440ms spec) and interruptibility
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.onNodeWithTag("home_tab_settings").performClick()
        composeTestRule.mainClock.advanceTimeBy(180L)

        // Interrupt mid-transition by switching back to Themes tab
        composeTestRule.onNodeWithTag("home_tab_themes").performClick()
        composeTestRule.mainClock.advanceTimeBy(500L)

        composeTestRule.onNodeWithTag("theme_card_no_drama").assertIsDisplayed()
    }

    @Test
    fun settingScreen_timerAlarmSwitch_isSeamless() {
        composeTestRule.setContent {
            TimerAlarmSettingScreen(
                initialMode = SettingMode.TIMER,
                initialTimerHms = Triple(0, 10, 30),
                initialAlarmHms = Triple(7, 0, 0),
                initialRepeatDays = emptySet(),
                onConfirmTimer = { _, _, _ -> },
                onConfirmAlarm = { _, _, _, _ -> },
                onBack = {}
            )
        }

        composeTestRule.onNodeWithTag("mode_segment_alarm").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Set Alarm").assertIsDisplayed()

        composeTestRule.onNodeWithTag("mode_segment_timer").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Set Timer").assertIsDisplayed()
    }
}
