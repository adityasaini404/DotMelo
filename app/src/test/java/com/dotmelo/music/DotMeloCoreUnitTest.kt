package com.dotmelo.music

import com.dotmelo.music.music.PartyRoomManager
import com.dotmelo.music.utils.AppUpdateManager
import com.dotmelo.music.utils.RegionNetworkHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DotMeloCoreUnitTest {

    @Test
    fun testUpdateSemverComparison() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(AppUpdateManager.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2.0-beta", "1.1.9"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.0", "1.0.1"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0-rc1", "1.0.0"))
    }

    @Test
    fun testPartyCodeGenerationFormat() {
        val codes = (1..50).map { PartyRoomManager.generateFourDigitCode() }
        for (code in codes) {
            assertEquals("Party code must be 4 chars: $code", 4, code.length)
            val num = code.toIntOrNull()
            assertTrue("Party code must be numeric 1000..9999: $code", num != null && num in 1000..9999)
        }
        assertTrue("Expected distinct party codes", codes.toSet().size > 10)
    }

    @Test
    fun testRegionAndNetworkSpeedTiers() {
        assertEquals("auto", RegionNetworkHelper.supportedRegions.first().first)
        assertTrue(RegionNetworkHelper.supportedRegions.any { it.first == "in" })
        assertTrue(RegionNetworkHelper.supportedRegions.any { it.first == "us" })

        assertEquals("320", RegionNetworkHelper.SpeedTier.FAST.preferredAudioQuality)
        assertEquals(1080, RegionNetworkHelper.SpeedTier.FAST.maxVideoHeight)
        assertEquals("160", RegionNetworkHelper.SpeedTier.BALANCED.preferredAudioQuality)
        assertEquals(720, RegionNetworkHelper.SpeedTier.BALANCED.maxVideoHeight)
        assertEquals("96", RegionNetworkHelper.SpeedTier.SAVER.preferredAudioQuality)
        assertEquals(480, RegionNetworkHelper.SpeedTier.SAVER.maxVideoHeight)

        val iso = RegionNetworkHelper.getCountryCode(null)
        assertEquals(2, iso.length)
        assertTrue(iso.all { it in 'a'..'z' })
    }
}
