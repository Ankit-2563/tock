package com.tock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcStatsLogicTest {

    @Test
    fun formatByteRate_formatsUnitsCleanly() {
        assertEquals("512 B/s", formatByteRate(512.0))
        assertEquals("250 KB/s", formatByteRate(250 * 1024.0))
        assertEquals("1.5 MB/s", formatByteRate(1.5 * 1024.0 * 1024.0))
    }

    @Test
    fun formatUptimeShort_formatsMinutesHoursAndDays() {
        assertEquals("42m", formatUptimeShort(42 * 60L))
        assertEquals("3h 15m", formatUptimeShort(3 * 3600L + 15 * 60L))
        assertEquals("2d 4h", formatUptimeShort(2 * 86400L + 4 * 3600L))
    }

    @Test
    fun agentHooksStatus_anyInstalled_reflectsAnyConfiguredAgent() {
        assertFalse(AgentHooksStatus().anyInstalled)
        assertTrue(AgentHooksStatus(claude = true).anyInstalled)
        assertTrue(AgentHooksStatus(codex = true).anyInstalled)
        assertTrue(AgentHooksStatus(cursor = true).anyInstalled)
    }
}
