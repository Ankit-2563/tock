package com.tock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalFoundationApi::class)
@RunWith(AndroidJUnit4::class)
class HotAppsLauncherTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleApps(count: Int): List<BridgeApp> =
        (0 until count).map { idx ->
            BridgeApp(id = "app_$idx", name = "App $idx", iconBase64 = "")
        }

    @Test
    fun pageStaysPreservedAfterReorderingAppsOnSecondPage() {
        var appsState by mutableStateOf(sampleApps(16))
        var latestReordered: List<BridgeApp>? = null
        var observedPage = -1

        composeRule.setContent {
            val pagerState = rememberPagerState(
                initialPage = 0,
                pageCount = { ((appsState.size + HOT_APPS_PAGE_SIZE - 1) / HOT_APPS_PAGE_SIZE).coerceAtLeast(1) }
            )
            observedPage = pagerState.currentPage
            HotAppsPager(
                apps = appsState,
                pagerState = pagerState,
                onAppTap = {},
                onAppsReordered = { newOrder ->
                    latestReordered = newOrder
                    appsState = newOrder
                },
                onUnpair = {}
            )
        }

        composeRule.waitForIdle()
        assertEquals(0, observedPage)
        composeRule.onNodeWithTag("hot_apps_dot_active_0").assertIsDisplayed()

        // Swipe left to Page 1 (2nd page)
        composeRule.onNodeWithTag("hot_apps_pager").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(1, observedPage)
        composeRule.onNodeWithTag("hot_apps_dot_active_1").assertIsDisplayed()
        composeRule.onNodeWithTag("hot_app_app_8").assertIsDisplayed()

        // Long-press and drag app_8 onto app_9's slot on Page 2
        composeRule.onNodeWithTag("hot_app_app_8").performTouchInput {
            longClick(center)
            down(center)
            moveBy(Offset(220f, 0f))
            up()
        }
        composeRule.waitForIdle()

        // Verify page did NOT reset to page 0 after state update / rearrangement!
        assertEquals(1, observedPage)
        composeRule.onNodeWithTag("hot_apps_dot_active_1").assertIsDisplayed()
        composeRule.onNodeWithTag("hot_app_app_8").assertIsDisplayed()
        // If callbacks fired, ensure order update did not force reset
        latestReordered?.let { assertEquals(16, it.size) }
    }

    @Test
    fun refreshingAppsWhileOnSecondPageDoesNotResetToFirstPage() {
        var appsState by mutableStateOf(sampleApps(16))
        var observedPage = -1

        composeRule.setContent {
            val pagerState = rememberPagerState(
                initialPage = 1,
                pageCount = { ((appsState.size + HOT_APPS_PAGE_SIZE - 1) / HOT_APPS_PAGE_SIZE).coerceAtLeast(1) }
            )
            observedPage = pagerState.currentPage
            HotAppsPager(
                apps = appsState,
                pagerState = pagerState,
                onAppTap = {},
                onAppsReordered = { appsState = it },
                onUnpair = {}
            )
        }

        composeRule.waitForIdle()
        assertEquals(1, observedPage)

        // Simulate background refresh installing one new app (app_16)
        composeRule.runOnUiThread {
            appsState = appsState + BridgeApp(id = "app_16", name = "App 16", iconBase64 = "")
        }
        composeRule.waitForIdle()

        // Current page stays 1 even though dot count grew from 2 to 3!
        assertEquals(1, observedPage)
        composeRule.onNodeWithTag("hot_apps_dot_active_1").assertIsDisplayed()
        composeRule.onNodeWithTag("hot_apps_dot_2").assertIsDisplayed()
        assertTrue(appsState.last().id == "app_16")
    }
}
