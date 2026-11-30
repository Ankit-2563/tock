package com.tock

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun homeScreen_displaysOnlyNoDramaThemeAndSwitchesTabs() {
        var selectedTheme: ClockTheme? = null

        composeTestRule.setContent {
            HomeScreen(
                uiState = HomeUiState(),
                timerState = TimerState(),
                alarmState = null,
                onSelectThemeAndLaunch = { selectedTheme = it },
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

        // Only No Drama theme is present; Default theme does not exist
        composeTestRule.onNodeWithTag("theme_card_no_drama").assertIsDisplayed()
        composeTestRule.onNodeWithTag("theme_card_default").assertDoesNotExist()

        composeTestRule.onNodeWithTag("theme_card_no_drama").performClick()
        assertEquals(ClockTheme.NO_DRAMA, selectedTheme)

        // Switch to Timer tab (independent empty state)
        composeTestRule.onNodeWithTag("home_tab_timer").performClick()
        composeTestRule.onNodeWithTag("empty_timer_screen").assertIsDisplayed()

        // Switch to Alarm tab (independent empty state)
        composeTestRule.onNodeWithTag("home_tab_alarm").performClick()
        composeTestRule.onNodeWithTag("empty_alarm_screen").assertIsDisplayed()

        // Switch to Settings tab
        composeTestRule.onNodeWithTag("home_tab_settings").performClick()
        composeTestRule.onNodeWithText("24-Hour Clock").assertIsDisplayed()
        composeTestRule.onNodeWithText("Configure Screen Saver (Auto-Start on Charge)").assertIsDisplayed()
    }
}
