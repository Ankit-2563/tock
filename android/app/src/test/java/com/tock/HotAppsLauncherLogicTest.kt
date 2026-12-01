package com.tock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HotAppsLauncherLogicTest {

    private fun fakeApp(idx: Int) = BridgeApp(
        id = "com.test.app$idx",
        name = "App $idx",
        iconBase64 = ""
    )

    @Test
    fun mergeOrder_preservesCustomPositionsAcrossRefreshAndHandlesInstallRemove() {
        val initial = (1..10).map { fakeApp(it) }
        // User reversed first two and moved app9 to front
        val customOrder = listOf(
            "com.test.app9", "com.test.app2", "com.test.app1",
            "com.test.app3", "com.test.app4", "com.test.app5",
            "com.test.app6", "com.test.app7", "com.test.app8",
            "com.test.app10"
        )

        // App4 uninstalled, App11 newly installed
        val refreshed = initial.filter { it.id != "com.test.app4" } + fakeApp(11)
        val merged = BridgeCache.mergeOrder(refreshed, customOrder)

        assertEquals(
            listOf(
                "com.test.app9", "com.test.app2", "com.test.app1",
                "com.test.app3", "com.test.app5", "com.test.app6",
                "com.test.app7", "com.test.app8", "com.test.app10",
                "com.test.app11"
            ),
            merged.map { it.id }
        )
    }

    @Test
    fun moveAppToPage_movesAcrossPagesForwardAndBackwardWithoutLosingApps() {
        val apps = (0 until 16).map { fakeApp(it) }.toMutableList()

        // Move app0 from Page 0 to Page 1 forward
        assertTrue(moveAppToPage(apps, "com.test.app0", targetPage = 1, movingForward = true))
        assertEquals(16, apps.size)
        // App0 should now be at index 8 (first slot of Page 1)
        assertEquals("com.test.app0", apps[8].id)

        // Move app12 from Page 1 back to Page 0 backward
        assertTrue(moveAppToPage(apps, "com.test.app12", targetPage = 0, movingForward = false))
        assertEquals(16, apps.size)
        // App12 should now be at index 7 (last slot of Page 0)
        assertEquals("com.test.app12", apps[7].id)
    }
}
