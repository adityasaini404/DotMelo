package com.dotmelo.music

import com.dotmelo.music.music.MusicRepository
import com.dotmelo.music.music.MusicTrack
import com.dotmelo.music.music.PartyMqttTransport
import com.dotmelo.music.music.PartyParticipant
import com.dotmelo.music.music.PartyRoomManager
import com.dotmelo.music.music.PartyRoomState
import com.dotmelo.music.music.PartySongRequest
import com.dotmelo.music.music.UserVaultManager
import com.dotmelo.music.music.YouTubeNewPipeSource
import com.dotmelo.music.utils.AppUpdateManager
import com.dotmelo.music.utils.RegionNetworkHelper
import com.dotmelo.music.utils.RemoteConfigAndPushManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DotMeloCoreUnitTest {

    @Test
    fun testUpdateSemverComparison() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2.1-beta", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("1.1.0", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.2.0-rc1", "1.2.0"))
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
            "dotmelo://party/4829",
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
    fun testPartyLiveAudioHostGate() {
        val idle = PartyRoomState(active = false, isHost = false, liveAudioAllowed = true)
        assertFalse(PartyRoomManager.canUseLiveAudio(idle))

        val hostLocked = PartyRoomState(active = true, isHost = true, liveAudioAllowed = false)
        assertTrue("Host can join live audio anytime in active room", PartyRoomManager.canUseLiveAudio(hostLocked))

        val guestLocked = PartyRoomState(active = true, isHost = false, liveAudioAllowed = false)
        assertFalse("Guest must wait until Host unlocks Live Audio", PartyRoomManager.canUseLiveAudio(guestLocked))

        val guestUnlocked = PartyRoomState(active = true, isHost = false, liveAudioAllowed = true)
        assertTrue("Guest can join Live Audio once Host turns it ON", PartyRoomManager.canUseLiveAudio(guestUnlocked))
    }

    @Test
    fun testEncryptedVaultRoundtripAndWrongPasswordRejected() {
        assertEquals("aditya_music", UserVaultManager.normalizeHandle(" @Aditya_Music! "))

        val secretPayload = """{"displayName":"Aditya","likedJson":"[1,2,3]","theme":"material_you"}"""
        val envelope = UserVaultManager.encryptTextForPassword(secretPayload, "@Aditya", "StrongPass#2026")
        assertFalse("Ciphertext envelope must never contain plaintext payload", envelope.contains("Aditya") && envelope.contains("material_you"))
        assertTrue(envelope.contains("PBKDF2-SHA256-AES256-GCM"))

        val decrypted = UserVaultManager.decryptTextWithPassword(envelope, "StrongPass#2026")
        assertEquals(secretPayload, decrypted)

        var wrongFailed = false
        try {
            UserVaultManager.decryptTextWithPassword(envelope, "WrongPass#123")
        } catch (_: Exception) {
            wrongFailed = true
        }
        assertTrue("Decrypting vault with wrong password must throw AEAD failure", wrongFailed)
    }

    @Test
    fun testPartyMillisecondSyncEpochSeqAndLatencyCompensation() {
        // Newer seq in same epoch accepts; stale or equal seq rejects
        val s1 = PartyRoomManager.shouldAcceptStatePacket(curEpoch = 100L, curSeq = 5L, incomingEpoch = 100L, incomingSeq = 6L)
        assertTrue(s1.first)
        assertEquals(100L to 6L, s1.second)

        val stale = PartyRoomManager.shouldAcceptStatePacket(curEpoch = 100L, curSeq = 6L, incomingEpoch = 100L, incomingSeq = 6L)
        assertFalse(stale.first)
        assertEquals(100L to 6L, stale.second)

        val older = PartyRoomManager.shouldAcceptStatePacket(curEpoch = 100L, curSeq = 6L, incomingEpoch = 100L, incomingSeq = 4L)
        assertFalse(older.first)

        // Newer epoch (host switched track or skipped) resets monotonic seq even if incomingSeq < curSeq
        val nextEpoch = PartyRoomManager.shouldAcceptStatePacket(curEpoch = 100L, curSeq = 50L, incomingEpoch = 200L, incomingSeq = 1L)
        assertTrue(nextEpoch.first)
        assertEquals(200L to 1L, nextEpoch.second)

        // Latency compensation adds exact one-way RTT when playing, and holds exact pos when paused
        assertEquals(
            42_135L,
            PartyRoomManager.computeLatencyCompensatedTargetPosMs(
                remotePosMs = 42_000L,
                isPlaying = true,
                remoteSentServerMs = 1_000_000L,
                localServerNowMs = 1_000_400L,
                oneWayRttMs = 135L
            )
        )
        assertEquals(
            42_320L,
            PartyRoomManager.computeLatencyCompensatedTargetPosMs(
                remotePosMs = 42_000L,
                isPlaying = true,
                remoteSentServerMs = 1_000_000L,
                localServerNowMs = 1_000_320L,
                oneWayRttMs = null
            )
        )
        assertEquals(
            42_000L,
            PartyRoomManager.computeLatencyCompensatedTargetPosMs(
                remotePosMs = 42_000L,
                isPlaying = false,
                remoteSentServerMs = 1_000_000L,
                localServerNowMs = 1_005_000L,
                oneWayRttMs = 120L
            )
        )
    }

    @Test
    fun testMqttWireCodecAndFragmentation() {
        val lenSmall = PartyMqttTransport.encodeRemainingLength(64)
        assertArrayEquals(byteArrayOf(64), lenSmall)
        val lenMulti = PartyMqttTransport.encodeRemainingLength(321)
        // 321 = 65 + 2 * 128 => [0xC1, 0x02]
        assertArrayEquals(byteArrayOf(0xC1.toByte(), 0x02), lenMulti)

        val connect = PartyMqttTransport.buildConnectPacket("dm_test_client", keepAliveSec = 25)
        assertEquals(0x10.toByte(), connect[0])

        val sub = PartyMqttTransport.buildSubscribePacket(packetId = 7, topicFilter = "dotmelo/party/v2/4812/#", qos = 1)
        assertEquals(0x82.toByte(), sub[0])

        val json = """{"type":"msg","room":"4812","sender":"Aditya","text":"Hello 🎵"}"""
        val pub1 = PartyMqttTransport.buildPublishPacket(
            topic = "dotmelo/party/v2/4812/events",
            payload = json,
            retain = true,
            qos = 1,
            packetId = 42
        )
        val pub2 = PartyMqttTransport.buildPublishPacket(
            topic = "dotmelo/party/v2/4812/sync",
            payload = """{"type":"sync_ping","t0":123}""",
            retain = false,
            qos = 0
        )

        // Decode concatenated stream
        val combined = pub1 + pub2
        val (pkts, rem) = PartyMqttTransport.decodePackets(combined)
        assertEquals(2, pkts.size)
        assertEquals(0, rem.size)
        assertEquals(3, pkts[0].type)
        assertEquals(1, pkts[0].qos)
        assertEquals(42, pkts[0].packetId)
        assertEquals("dotmelo/party/v2/4812/events", pkts[0].topic)
        assertEquals(json, pkts[0].payload)
        assertEquals(3, pkts[1].type)
        assertEquals(0, pkts[1].qos)
        assertEquals("dotmelo/party/v2/4812/sync", pkts[1].topic)

        // Decode split across partial frame boundary
        val splitPoint = 12
        val partA = combined.copyOfRange(0, splitPoint)
        val partB = combined.copyOfRange(splitPoint, combined.size)
        val (pktsA, remA) = PartyMqttTransport.decodePackets(partA)
        assertEquals(0, pktsA.size)
        val (pktsB, remB) = PartyMqttTransport.decodePackets(remA + partB)
        assertEquals(2, pktsB.size)
        assertEquals(0, remB.size)
    }

    @Test
    fun testGuestNameValidationAndSanitization() {
        assertTrue(UserVaultManager.validateGuestName("   ").isFailure)
        assertTrue(UserVaultManager.validateGuestName("A").isFailure)
        assertTrue(UserVaultManager.validateGuestName("system").isFailure)
        assertTrue(UserVaultManager.validateGuestName("Admin").isFailure)

        val cleaned = UserVaultManager.validateGuestName("  <b>Aditya</b>   Saini  ").getOrNull()
        assertEquals("bAditya/b Saini", cleaned)

        val longClipped = UserVaultManager.validateGuestName("VeryLongGuestDisplayNameExceedingLimit").getOrNull()
        assertEquals(22, longClipped?.length)
    }

    @Test
    fun testPartyParticipantDisambiguationAndHostTag() {
        val host = PartyParticipant(sessionId = "a1b2c3d4", name = "Aditya", isHost = true, lastSeenMs = 1L)
        val guestDup = PartyParticipant(sessionId = "f9e8d7c6", name = "Aditya", isHost = false, lastSeenMs = 2L)
        val unique = PartyParticipant(sessionId = "11223344", name = "Priya", isHost = false, lastSeenMs = 3L)
        val all = listOf(host, guestDup, unique)

        assertEquals("Aditya #a1b2 (Host)", PartyRoomManager.formatDisambiguatedParticipantLabel(host, all))
        assertEquals("Aditya #f9e8", PartyRoomManager.formatDisambiguatedParticipantLabel(guestDup, all))
        assertEquals("Priya", PartyRoomManager.formatDisambiguatedParticipantLabel(unique, all))
    }

    @Test
    fun testBhojpuriStrictQueueExcludesBhaktiUnlessDevotionalSeed() {
        val pop1 = MusicTrack("b1", "Lollipop Lagelu", "Pawan Singh", "Bhojpuri Hits", 200, "", "", "", "", "", "", "")
        val pop2 = MusicTrack("b2", "Nathuniya", "Khesari Lal Yadav", "Bhojpuri Party", 210, "", "", "", "", "", "", "")
        val pop3 = MusicTrack("b3", "Devra Nihare", "Pawan Singh", "Bhojpuri Song", 190, "", "", "", "", "", "", "")
        val bhakti = MusicTrack("d1", "Jai Maa Durga Bhajan", "Pawan Singh", "Devi Geet Bhakti", 240, "", "", "", "", "", "", "")
        val mixed = listOf(pop1, bhakti, pop2, pop3)

        val cleanPop = MusicRepository.filterTracksForStrictLanguage("bhojpuri", mixed, allowDevotional = false)
        assertEquals(3, cleanPop.size)
        assertFalse(cleanPop.any { it.id == "d1" })

        val withBhakti = MusicRepository.filterTracksForStrictLanguage("bhojpuri", mixed, allowDevotional = true)
        assertEquals(4, withBhakti.size)
        assertTrue(MusicRepository.isDevotionalTrack(bhakti))
        assertFalse(MusicRepository.isDevotionalTrack(pop1))
    }

    @Test
    fun testRemoteMaintenanceAndPushConfigParsing() {
        assertNull(RemoteConfigAndPushManager.parseConfig(""))
        assertNull(RemoteConfigAndPushManager.parseConfig("{bad json"))

        val sample = """
            {
              "maintenance": {
                "enabled": true,
                "title": "DotMelo Server Upgrade",
                "message": "App is under maintenance. Please try after 3 hours.",
                "eta": "Back by 6:00 PM IST",
                "allowOfflineVault": false
              },
              "pushNotification": {
                "id": "broadcast_201",
                "enabled": true,
                "title": "New M3 Studio Update",
                "body": "Check out the redesigned Lyrics Studio!",
                "action": "search",
                "query": "Arijit Singh"
              }
            }
        """.trimIndent()

        val cfg = RemoteConfigAndPushManager.parseConfig(sample)
        assertNotNull(cfg)
        requireNotNull(cfg)
        assertTrue(cfg.maintenance.enabled)
        assertEquals("DotMelo Server Upgrade", cfg.maintenance.title)
        assertEquals("App is under maintenance. Please try after 3 hours.", cfg.maintenance.message)
        assertEquals("Back by 6:00 PM IST", cfg.maintenance.eta)
        assertFalse(cfg.maintenance.allowOfflineVault)

        assertTrue(cfg.pushNotification.enabled)
        assertEquals("broadcast_201", cfg.pushNotification.id)
        assertEquals("New M3 Studio Update", cfg.pushNotification.title)
        assertEquals("search", cfg.pushNotification.action)
        assertEquals("Arijit Singh", cfg.pushNotification.query)
    }

    @Test
    fun testLiquidSpringConvergenceAndInterruptibleVelocity() {
        val solver = com.dotmelo.music.music.LiquidSpring.SpringSolver(
            0f,
            com.dotmelo.music.music.LiquidSpring.SPEC_NAV_LENS
        )
        solver.setTarget(4.0f)
        repeat(6) { solver.step(0.016f) }
        val midPos = solver.value
        val midVel = solver.velocity
        assertTrue("Spring should have moved positively in flight", midPos > 0.1f)
        assertTrue("Spring should carry positive momentum", midVel > 0.5f)

        // Reverse target mid-flight: velocity must be preserved without resetting to zero
        solver.setTarget(1.0f)
        assertEquals(midVel, solver.velocity, 0.0001f)

        var active = true
        var ticks = 0
        while (active && ticks < 180) {
            active = solver.step(0.016f)
            ticks++
        }
        assertFalse("Spring should settle cleanly on reversed target", active)
        assertEquals(1.0f, solver.value, 0.005f)
        assertEquals(0.0f, solver.velocity, 0.05f)
    }

    @Test
    fun testLiquidSpringVelocityStretchCappedAndRubberBand() {
        val stretchIdle = com.dotmelo.music.music.LiquidSpring.computeVelocityStretch(0f)
        assertEquals(1.0f, stretchIdle, 0.0001f)

        val stretchModerate = com.dotmelo.music.music.LiquidSpring.computeVelocityStretch(1200f)
        assertTrue(stretchModerate > 1.05f && stretchModerate < 1.30f)

        val stretchExtreme = com.dotmelo.music.music.LiquidSpring.computeVelocityStretch(250_000f)
        assertTrue("Stretch must remain capped <= 30%", stretchExtreme <= 1.3001f && stretchExtreme >= 1.29f)

        val nearEdge = com.dotmelo.music.music.LiquidSpring.computeRubberBandOffset(20f, 1000f)
        assertTrue("Initial pull should feel ~0.5x finger displacement", nearEdge in 8.5f..11.0f)

        val deepPull = com.dotmelo.music.music.LiquidSpring.computeRubberBandOffset(10_000f, 1000f)
        assertTrue("Asymptotic rubber band must stay strictly bounded", deepPull in 200f..260.1f)

        val negPull = com.dotmelo.music.music.LiquidSpring.computeRubberBandOffset(-180f, 1000f)
        val posPull = com.dotmelo.music.music.LiquidSpring.computeRubberBandOffset(180f, 1000f)
        assertEquals(-posPull, negPull, 0.001f)
    }
}
