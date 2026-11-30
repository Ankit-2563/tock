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
class ScreenTimeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun screenTimeScreen_displaysTimeSavedAndSwitchesPeriods() {
        val sampleData = ScreenTimeData(
            totalMinutes = 204L, // 3h 24m
            deltaPercent = 28,
            bars = List(24) { idx -> if (idx % 2 == 0) 0f else (idx % 6) / 5f },
            axisLabels = listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM")
        )

        composeTestRule.setContent {
            ScreenTimeScreen(
                onSwipeUpToClose = {},
                overrideData = sampleData
            )
        }

        composeTestRule.onNodeWithTag("screen_time_screen").assertIsDisplayed()
        composeTestRule.onNodeWithText("Time Saved").assertIsDisplayed()
        composeTestRule.onNodeWithText("3h 24m").assertIsDisplayed()
        composeTestRule.onNodeWithTag("screen_time_chart").assertIsDisplayed()

        composeTestRule.onNodeWithTag("screen_time_period_week").performClick()
        composeTestRule.onNodeWithTag("screen_time_period_month").performClick()
        composeTestRule.onNodeWithTag("screen_time_period_today").performClick()
    }
}
