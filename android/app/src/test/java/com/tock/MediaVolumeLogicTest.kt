package com.tock

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaVolumeLogicTest {

    @Test
    fun volumeWaveLevel_mutedOrZero_returnsZeroForCrossLine() {
        assertEquals(0, volumeWaveLevel(0f, isMuted = false))
        assertEquals(0, volumeWaveLevel(0.004f, isMuted = false))
        assertEquals(0, volumeWaveLevel(0.65f, isMuted = true))
        assertEquals(0, volumeWaveLevel(1.0f, isMuted = true))
    }

    @Test
    fun volumeWaveLevel_lowMediumFull_returnsOneTwoThreeWaves() {
        assertEquals(1, volumeWaveLevel(0.10f, isMuted = false))
        assertEquals(1, volumeWaveLevel(0.34f, isMuted = false))

        assertEquals(2, volumeWaveLevel(0.35f, isMuted = false))
        assertEquals(2, volumeWaveLevel(0.50f, isMuted = false))
        assertEquals(2, volumeWaveLevel(0.70f, isMuted = false))

        assertEquals(3, volumeWaveLevel(0.71f, isMuted = false))
        assertEquals(3, volumeWaveLevel(1.00f, isMuted = false))
    }
}
