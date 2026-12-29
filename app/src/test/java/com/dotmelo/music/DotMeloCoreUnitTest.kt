package com.dotmelo.music

import com.dotmelo.music.music.MusicRepository
import com.dotmelo.music.music.MusicTrack
import com.dotmelo.music.music.PartyRoomManager
import com.dotmelo.music.music.PartyRoomState
import com.dotmelo.music.music.PartySongRequest
import com.dotmelo.music.music.YouTubeNewPipeSource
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
        assertEquals(
            "https://adityasaini404.github.io/DotMelo/player.html?party=4829",
            PartyRoomManager.shareInviteUrl("4829")
        )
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

    @Test
    fun testHindiStrictQueueLanguageAndHdThumbs() {
        val hindi = MusicTrack(id = "h1", title = "Tum Hi Aana", artist = "Jubin Nautiyal, Payal Dev")
        val hindi2 = MusicTrack(id = "h2", title = "Kesariya", artist = "Pritam, Arijit Singh")
        val hindi3 = MusicTrack(id = "h3", title = "Apna Bana Le", artist = "Arijit Singh")
        val tamil = MusicTrack(id = "t1", title = "Why This Kolaveri", artist = "Anirudh Ravichander, Dhanush")
        val telugu = MusicTrack(id = "te1", title = "Pushpa Theme", artist = "Devi Sri Prasad, Allu Arjun")

        assertEquals("hindi", MusicRepository.inferTrackLanguage(hindi))
        assertEquals("tamil", MusicRepository.inferTrackLanguage(tamil))
        assertEquals("telugu", MusicRepository.inferTrackLanguage(telugu))

        val filtered = MusicRepository.filterTracksForStrictLanguage(
            "hindi",
            listOf(hindi, tamil, hindi2, telugu, hindi3)
        )
        assertTrue(filtered.any { it.id == "h1" })
        assertTrue(filtered.any { it.id == "h2" })
        assertFalse("South track must not pollute Hindi strict radio", filtered.any { it.id == "t1" || it.id == "te1" })

        val ytHd = YouTubeNewPipeSource.upgradeThumbUrl("https://i.ytimg.com/vi/abc123def45/hqdefault.jpg")
        assertTrue(ytHd.endsWith("/maxresdefault.jpg"))
        val gHd = YouTubeNewPipeSource.upgradeThumbUrl("https://lh3.googleusercontent.com/xyz=w120-h120-l90-rj")
        assertTrue(gHd.contains("=w800-h800-l90-rj"))
    }

    @Test
    fun testPartySongApprovalFilterQueue() {
        val tr1 = MusicTrack(id = "t1", title = "Kesariya", artist = "Arijit Singh")
        val tr2 = MusicTrack(id = "t2", title = "Apna Bana Le", artist = "Arijit Singh")
        val req1 = PartySongRequest(id = "r1", sender = "Rahul", track = tr1, tsMs = 1000L)
        val reqDup = PartySongRequest(id = "r99", sender = "rahul", track = tr1.copy(title = "kesariya"), tsMs = 1200L)
        val reqOther = PartySongRequest(id = "r2", sender = "Neha", track = tr2, tsMs = 1300L)

        var list = PartyRoomManager.enqueuePendingRequest(emptyList(), req1)
        assertEquals(1, list.size)

        list = PartyRoomManager.enqueuePendingRequest(list, reqDup)
        assertEquals("Duplicate guest suggestion should be ignored", 1, list.size)

        list = PartyRoomManager.enqueuePendingRequest(list, reqOther)
        assertEquals(2, list.size)
        assertEquals("Apna Bana Le", list.last().track.title)
    }

    @Test
    fun testPartyVoiceChatHostGateAndDuration() {
        val idle = PartyRoomState(active = false, isHost = false, voiceEnabled = true)
        assertFalse(PartyRoomManager.canGuestUseVoiceChat(idle))

        val hostLocked = PartyRoomState(active = true, isHost = true, voiceEnabled = false)
        assertTrue("Host can talk anytime in active party", PartyRoomManager.canGuestUseVoiceChat(hostLocked))

        val guestLocked = PartyRoomState(active = true, isHost = false, voiceEnabled = false)
        assertFalse("Guest must be blocked until Host unlocks Voice Chat", PartyRoomManager.canGuestUseVoiceChat(guestLocked))

        val guestUnlocked = PartyRoomState(active = true, isHost = false, voiceEnabled = true)
        assertTrue("Guest can talk once Host turns Voice Chat ON", PartyRoomManager.canGuestUseVoiceChat(guestUnlocked))

        assertEquals("0:05", PartyRoomManager.formatVoiceDuration(5))
        assertEquals("0:01", PartyRoomManager.formatVoiceDuration(0))
    }
}
