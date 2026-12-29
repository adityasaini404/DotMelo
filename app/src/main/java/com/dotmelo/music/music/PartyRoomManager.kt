package com.dotmelo.music.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.dotmelo.music.utils.NetClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

data class PartyReactionEvent(
    val id: String,
    val sender: String,
    val text: String,
    val tsMs: Long,
    val isMine: Boolean = false,
    val kind: String = "chat", // "chat" | "system" | "song_request"
    val senderSessionId: String = "",
    val deliveryState: String = "delivered", // "sending" | "sent" | "delivered" | "failed"
    val replyToSender: String = "",
    val replyToText: String = "",
    val songTrack: MusicTrack? = null,
    val requestId: String = ""
)

data class PartyParticipant(
    val sessionId: String,
    val name: String,
    val isHost: Boolean = false,
    val lastSeenMs: Long = 0L
)

data class PartySongRequest(
    val id: String,
    val sender: String,
    val track: MusicTrack,
    val tsMs: Long
)

data class PartyRoomState(
    val active: Boolean = false,
    val roomCode: String = "",
    val isHost: Boolean = false,
    val djOpen: Boolean = false,
    val liveAudioAllowed: Boolean = false,
    val liveAudioJoined: Boolean = false,
    val liveAudioMuted: Boolean = false,
    val liveAudioPeers: Int = 0,
    val liveAudioStatus: String = "",
    val memberName: String = "You",
    val memberSessionId: String = "",
    val hostName: String = "",
    val connected: Boolean = false,
    val connectedBrokers: Int = 0,
    val reconnecting: Boolean = false,
    val syncedTrackTitle: String = "",
    val syncedArtist: String = "",
    val syncedTrackImg: String = "",
    val syncedIsPlaying: Boolean = false,
    val syncedQueue: List<MusicTrack> = emptyList(),
    val syncedQueueIndex: Int = 0,
    val statusText: String = "",
    val syncOffsetMs: Long = 0L,
    val rttMs: Int = 0,
    val reactions: List<PartyReactionEvent> = emptyList(),
    val participants: List<PartyParticipant> = emptyList(),
    val membersSeen: Set<String> = emptySet(),
    val pendingRequests: List<PartySongRequest> = emptyList()
)

/**
 * Real-time 4-digit Listening Party Engine (`v2.0` Dual-Broker MQTT-over-WSS + ntfy fallback):
 * - Instant cross-device delivery (Laptop <-> Android) via dual MQTT WebSocket brokers (`HiveMQ` + `EMQX`)
 *   with automatic reconnect, retained state snapshots, per-room isolation, and ACK delivery states
 * - Zero-login guest joining with unique persistent `guestSessionId`, participant presence roster,
 *   and automatic chat history restoration across refreshes/reconnects
 * - Millisecond playback sync with RTT `sync_ping/sync_pong` + playback-rate micro-catchup
 */
object PartyRoomManager {

    private const val PREFS_CHAT_CACHE = "dotmelo_party_chat_cache"
    private const val TOPIC_PREFIX = "dotmelo_party_v1_"
    private const val MAX_JSON_BYTES = 3150

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val devicePeerId = UUID.randomUUID().toString().replace("-", "").take(10)
    private val remoteSyncToken = AtomicLong(0L)
    private val seqGenerator = AtomicLong(0L)

    private val _roomState = MutableStateFlow(PartyRoomState())
    val roomState: StateFlow<PartyRoomState> = _roomState.asStateFlow()

    private var appContext: Context? = null
    private var ntfyWs: WebSocket? = null
    private var hostHeartbeatJob: Job? = null
    private var presenceJob: Job? = null
    private var syncPingJob: Job? = null
    private var ntfyPollJob: Job? = null
    private var lastAppliedEpoch: Long = 0L
    private var lastAppliedSeq: Long = 0L
    private var activeRoomEpoch: Long = 0L
    private var lastBroadcastKey: String = ""
    private var lastBroadcastAtMs: Long = 0L

    @Volatile
    private var serverClockOffsetMs: Long = 0L
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>(700, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 600
        })
    )

    @Volatile
    private var resolvingTrackSignature: String = ""
    @Volatile
    private var pendingSyncTargetPosMs: Long = 0L
    @Volatile
    private var pendingSyncShouldPlay: Boolean = false
    @Volatile
    private var pendingSyncedQueue: List<MusicTrack> = emptyList()
    @Volatile
    private var pendingSyncedIndex: Int = 0

    private fun ntfyTopicForCode(code: String): String = "${TOPIC_PREFIX}${code.trim()}"
    private fun mqttStateTopic(code: String): String = "dotmelo/party/v2/${code.trim()}/state"
    private fun mqttEventsTopic(code: String): String = "dotmelo/party/v2/${code.trim()}/events"
    private fun mqttSyncTopic(code: String): String = "dotmelo/party/v2/${code.trim()}/sync"

    fun generateFourDigitCode(): String = Random.nextInt(1000, 10000).toString()

    fun shareInviteUrl(code: String): String =
        "https://adityasaini404.github.io/DotMelo/?party=${code.trim()}"

    fun canUseLiveAudio(state: PartyRoomState): Boolean =
        state.active && (state.isHost || state.liveAudioAllowed)

    fun serverNowMs(): Long = System.currentTimeMillis() + serverClockOffsetMs

    fun shouldAcceptStatePacket(
        curEpoch: Long,
        curSeq: Long,
        incomingEpoch: Long,
        incomingSeq: Long
    ): Pair<Boolean, Pair<Long, Long>> {
        if (incomingEpoch > 0L && incomingEpoch != curEpoch) {
            return true to (incomingEpoch to incomingSeq.coerceAtLeast(1L))
        }
        if (incomingSeq <= 0L) return true to (curEpoch to curSeq)
        return if (incomingSeq > curSeq) {
            true to (curEpoch to incomingSeq)
        } else {
            false to (curEpoch to curSeq)
        }
    }

    fun computeLatencyCompensatedTargetPosMs(
        remotePosMs: Long,
        isPlaying: Boolean,
        remoteSentServerMs: Long,
        localServerNowMs: Long,
        oneWayRttMs: Long? = null
    ): Long {
        if (!isPlaying) return remotePosMs.coerceAtLeast(0L)
        val delta = oneWayRttMs?.coerceIn(0L, 12_000L)
            ?: (localServerNowMs - remoteSentServerMs).coerceIn(0L, 15_000L)
        return (remotePosMs + delta).coerceAtLeast(0L)
    }

    fun formatDisambiguatedParticipantLabel(
        target: PartyParticipant,
        all: List<PartyParticipant>
    ): String {
        val dupCount = all.count { it.name.equals(target.name, ignoreCase = true) }
        val tag = if (dupCount > 1 && target.sessionId.isNotBlank()) " #${target.sessionId.take(4)}" else ""
        return if (target.isHost) "${target.name}$tag (Host)" else "${target.name}$tag"
    }

    fun createParty(context: Context, hostNickname: String = ""): String {
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val profile = UserVaultManager.ensureInitialized(app)
        val cleanName = hostNickname.trim().ifBlank { profile.displayName }.ifBlank { "Host" }.take(22)
        val sessionId = profile.guestSessionId.ifBlank { devicePeerId }
        val code = generateFourDigitCode()
        activeRoomEpoch = System.currentTimeMillis() + Random.nextLong(100, 9999)
        seqGenerator.set(0L)
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        lastBroadcastKey = ""
        resolvingTrackSignature = ""
        seenEventIds.clear()

        val cachedHistory = loadCachedHistory(app, code, sessionId)
        val curPb = MusicPlayerController.state.value
        val curTr = curPb.currentTrack
        val selfPart = PartyParticipant(sessionId = sessionId, name = cleanName, isHost = true, lastSeenMs = System.currentTimeMillis())

        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = true,
            djOpen = false,
            liveAudioAllowed = false,
            memberName = cleanName,
            memberSessionId = sessionId,
            hostName = cleanName,
            connected = false,
            connectedBrokers = 0,
            reconnecting = true,
            syncedTrackTitle = curTr?.title.orEmpty(),
            syncedArtist = curTr?.artist.orEmpty(),
            syncedTrackImg = curTr?.imageUrl.orEmpty(),
            syncedIsPlaying = curPb.isPlaying,
            syncedQueue = curPb.queue,
            syncedQueueIndex = curPb.currentIndex,
            statusText = if (curTr != null) "Live #$code • ${curTr.title}" else "Live #$code • Connecting...",
            reactions = cachedHistory,
            participants = listOf(selfPart),
            membersSeen = setOf(cleanName)
        )

        startRealtimeTransports(code, isHost = true, sessionId = sessionId, memberName = cleanName)
        broadcastHostState(force = true)
        startHostHeartbeat()
        startPresenceLoop(code)
        return code
    }

    fun joinParty(
        context: Context,
        rawCode: String,
        nickname: String = "",
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val code = rawCode.filter { it.isDigit() }
        if (code.length != 4) {
            onResult?.invoke(false, "Enter a valid 4-digit Party code")
            return
        }
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val profile = UserVaultManager.ensureInitialized(app)
        val cleanName = nickname.trim().ifBlank { profile.displayName }.ifBlank { "Guest" }.take(22)
        val sessionId = profile.guestSessionId.ifBlank { devicePeerId }
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        resolvingTrackSignature = ""
        seenEventIds.clear()

        val cachedHistory = loadCachedHistory(app, code, sessionId)
        val selfPart = PartyParticipant(sessionId = sessionId, name = cleanName, isHost = false, lastSeenMs = System.currentTimeMillis())

        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = false,
            memberName = cleanName,
            memberSessionId = sessionId,
            connected = false,
            connectedBrokers = 0,
            reconnecting = true,
            statusText = "Connecting to Room #$code...",
            reactions = cachedHistory,
            participants = listOf(selfPart),
            membersSeen = setOf(cleanName)
        )

        startRealtimeTransports(code, isHost = false, sessionId = sessionId, memberName = cleanName)
        startPresenceLoop(code)
        startGuestSyncPingLoop(code)

        scope.launch {
            delay(450L)
            publishPresence(code, isJoin = true)
            requestHistoryFromRoom(code)
            publishEvent(
                code = code,
                mqttTopic = mqttEventsTopic(code),
                obj = JSONObject().apply {
                    put("type", "reaction")
                    put("room", code)
                    put("senderId", devicePeerId)
                    put("sessionId", sessionId)
                    put("sender", cleanName)
                    put("text", "joined the party")
                    put("kind", "system")
                    put("clientId", "join_${devicePeerId}_${System.currentTimeMillis()}")
                    put("sentAtMs", serverNowMs())
                }
            )
            sendSyncPing(code)
            mainHandler.post {
                onResult?.invoke(true, "Joined Party #$code! Real-time sync active")
            }
        }
    }

    fun updateMemberDisplayName(context: Context, newName: String) {
        val clean = UserVaultManager.validateGuestName(newName).getOrNull() ?: return
        UserVaultManager.setGuestProfile(context, clean)
        val st = _roomState.value
        if (!st.active) return
        val sessionId = st.memberSessionId.ifBlank { devicePeerId }
        val updatedParts = st.participants.map {
            if (it.sessionId == sessionId) it.copy(name = clean) else it
        }
        _roomState.value = st.copy(
            memberName = clean,
            hostName = if (st.isHost) clean else st.hostName,
            participants = updatedParts,
            membersSeen = (updatedParts.map { it.name }.toSet() + clean)
        )
        publishPresence(st.roomCode, isJoin = false)
        if (st.isHost) broadcastHostState(force = true)
    }

    fun ensureConnected() {
        val st = _roomState.value
        if (!st.active) return
        PartyMqttTransport.forceReconnectIfNeeded()
    }

    fun resyncNow(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4 || st.isHost) {
            onDone?.invoke(false)
            return
        }
        appContext = context.applicationContext
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        resolvingTrackSignature = ""
        PartyMqttTransport.forceReconnectIfNeeded()
        scope.launch {
            requestHistoryFromRoom(st.roomCode)
            sendSyncPing(st.roomCode)
            val fallbackFound = pollNtfySnapshot(st.roomCode, sinceWindow = "20m")
            mainHandler.post { onDone?.invoke(fallbackFound || PartyMqttTransport.connectedBrokerCount() > 0) }
        }
    }

    fun leaveParty(silent: Boolean = false) {
        val cur = _roomState.value
        if (cur.active && !silent) {
            val code = cur.roomCode
            val msg = if (cur.isHost) "ended the party" else "left the party"
            scope.launch {
                publishEvent(
                    code = code,
                    mqttTopic = mqttEventsTopic(code),
                    obj = JSONObject().apply {
                        put("type", "leave")
                        put("room", code)
                        put("senderId", devicePeerId)
                        put("sessionId", cur.memberSessionId)
                        put("sender", cur.memberName)
                        put("text", msg)
                        put("sentAtMs", serverNowMs())
                    }
                )
            }
        }
        leaveLiveAudio()
        remoteSyncToken.incrementAndGet()
        resolvingTrackSignature = ""
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = null
        presenceJob?.cancel()
        presenceJob = null
        syncPingJob?.cancel()
        syncPingJob = null
        ntfyPollJob?.cancel()
        ntfyPollJob = null
        PartyMqttTransport.stop()
        runCatching { ntfyWs?.close(1000, "leave") }
        ntfyWs = null
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        _roomState.value = PartyRoomState()
    }

    fun toggleDjOpen(open: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(djOpen = open)
        scope.launch {
            publishReactionPayload(
                st.roomCode,
                st.memberName,
                if (open) "turned Auto-Approve Suggestions ON" else "enabled Host Approval Queue",
                kind = "system"
            )
        }
        broadcastHostState(force = true)
    }

    fun toggleLiveAudioAllowed(enabled: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(liveAudioAllowed = enabled)
        if (!enabled && st.liveAudioJoined) leaveLiveAudio()
        scope.launch {
            publishReactionPayload(
                st.roomCode,
                st.memberName,
                if (enabled) "unlocked Live Audio Chat" else "locked Live Audio Chat",
                kind = "system"
            )
        }
        broadcastHostState(force = true)
    }

    fun joinLiveAudio(context: Context) {
        val st = _roomState.value
        if (!canUseLiveAudio(st)) {
            Toast.makeText(context, "Host hasn't unlocked Live Audio yet", Toast.LENGTH_SHORT).show()
            return
        }
        if (st.liveAudioJoined) return
        appContext = context.applicationContext
        _roomState.value = st.copy(
            liveAudioJoined = true,
            liveAudioMuted = false,
            liveAudioStatus = "Connecting mic..."
        )
        MusicPlayerController.setVoiceDucking(true)
        PartyLiveAudioBridge.start(
            context = context,
            selfPeerId = devicePeerId,
            roomCode = st.roomCode,
            onStatus = { count, label ->
                val cur = _roomState.value
                if (cur.active && cur.liveAudioJoined) {
                    _roomState.value = cur.copy(liveAudioPeers = count, liveAudioStatus = label)
                }
            },
            onSignalOut = { sig ->
                val cur = _roomState.value
                if (!cur.active) return@start
                val wrapper = JSONObject().apply {
                    put("type", "rtc")
                    put("room", cur.roomCode)
                    put("senderId", devicePeerId)
                    put("signal", sig)
                }
                scope.launch { publishEvent(cur.roomCode, mqttSyncTopic(cur.roomCode), wrapper) }
            }
        )
    }

    fun leaveLiveAudio() {
        PartyLiveAudioBridge.stop()
        MusicPlayerController.setVoiceDucking(false)
        val cur = _roomState.value
        if (cur.liveAudioJoined || cur.liveAudioStatus.isNotBlank()) {
            _roomState.value = cur.copy(
                liveAudioJoined = false,
                liveAudioMuted = false,
                liveAudioPeers = 0,
                liveAudioStatus = ""
            )
        }
    }

    fun toggleLiveAudioMute() {
        val cur = _roomState.value
        if (!cur.liveAudioJoined) return
        val nextMuted = !cur.liveAudioMuted
        _roomState.value = cur.copy(liveAudioMuted = nextMuted)
        PartyLiveAudioBridge.setMuted(nextMuted)
    }

    fun clearChat() {
        val cur = _roomState.value
        if (!cur.active) return
        _roomState.value = cur.copy(reactions = emptyList())
        appContext?.let { saveCachedHistory(it, cur.roomCode, emptyList()) }
    }

    fun sendReaction(emojiOrText: String, replyTo: PartyReactionEvent? = null) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) return
        val clean = emojiOrText.trim().take(240)
        if (clean.isBlank()) return
        val now = serverNowMs()
        val cid = "c_${devicePeerId}_${System.currentTimeMillis()}"
        seenEventIds.add(cid)
        val replySender = replyTo?.sender?.take(22).orEmpty()
        val replyText = replyTo?.text?.take(90).orEmpty()
        val localEv = PartyReactionEvent(
            id = cid,
            sender = st.memberName,
            text = clean,
            tsMs = now,
            isMine = true,
            kind = "chat",
            senderSessionId = st.memberSessionId,
            deliveryState = "sending",
            replyToSender = replySender,
            replyToText = replyText
        )
        prependReactionAndCache(localEv)
        dispatchChatPayload(st.roomCode, cid, st.memberName, st.memberSessionId, clean, replySender, replyText, now)
    }

    fun retryMessage(eventId: String) {
        val st = _roomState.value
        if (!st.active) return
        val ev = st.reactions.firstOrNull { it.id == eventId && it.isMine } ?: return
        updateReactionDeliveryState(eventId, "sending")
        dispatchChatPayload(
            st.roomCode,
            ev.id,
            st.memberName,
            st.memberSessionId,
            ev.text,
            ev.replyToSender,
            ev.replyToText,
            ev.tsMs
        )
    }

    private fun dispatchChatPayload(
        roomCode: String,
        cid: String,
        sender: String,
        sessionId: String,
        cleanText: String,
        replySender: String,
        replyText: String,
        sentAtMs: Long
    ) {
        val obj = JSONObject().apply {
            put("type", "reaction")
            put("room", roomCode)
            put("senderId", devicePeerId)
            put("sessionId", sessionId)
            put("sender", sender)
            put("text", cleanText)
            put("kind", "chat")
            put("clientId", cid)
            if (replySender.isNotBlank()) put("replySender", replySender)
            if (replyText.isNotBlank()) put("replyText", replyText)
            put("sentAtMs", sentAtMs)
        }
        scope.launch {
            val sent = publishEvent(roomCode, mqttEventsTopic(roomCode), obj, qos1 = true) { pubAcked ->
                val cur = _roomState.value.reactions.firstOrNull { it.id == cid }?.deliveryState
                if (pubAcked && cur == "sending") {
                    updateReactionDeliveryState(cid, "sent")
                } else if (!pubAcked && cur == "sending") {
                    updateReactionDeliveryState(cid, "failed")
                }
            }
            if (!sent) {
                updateReactionDeliveryState(cid, "failed")
            } else {
                val cur = _roomState.value.reactions.firstOrNull { it.id == cid }?.deliveryState
                if (cur == "sending") updateReactionDeliveryState(cid, "sent")
            }
        }
    }

    private fun updateReactionDeliveryState(eventId: String, newState: String) {
        val cur = _roomState.value
        val updated = cur.reactions.map { ev ->
            if (ev.id == eventId) {
                val rank = mapOf("failed" to 0, "sending" to 1, "sent" to 2, "delivered" to 3)
                val keepNew = newState == "failed" || (rank[newState] ?: 0) >= (rank[ev.deliveryState] ?: 0)
                if (keepNew) ev.copy(deliveryState = newState) else ev
            } else ev
        }
        _roomState.value = cur.copy(reactions = updated)
        appContext?.let { saveCachedHistory(it, cur.roomCode, updated) }
    }

    fun suggestOrPlayTrack(track: MusicTrack, addToQueueOnly: Boolean = false) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || st.roomCode.length != 4) return
        if (st.isHost) {
            mainHandler.post {
                if (addToQueueOnly) MusicPlayerController.addToQueue(ctx, track)
                else MusicPlayerController.playSingleTrack(ctx, track)
            }
            return
        }
        val cid = "req_${devicePeerId}_${System.currentTimeMillis()}"
        seenEventIds.add(cid)
        val payload = JSONObject().apply {
            put("type", "request")
            put("room", st.roomCode)
            put("senderId", devicePeerId)
            put("sessionId", st.memberSessionId)
            put("sender", st.memberName)
            put("clientId", cid)
            put("queueOnly", addToQueueOnly)
            put("sentAtMs", serverNowMs())
            put("track", encodeTrackJson(track, compact = true))
        }
        val note = PartyReactionEvent(
            id = cid,
            sender = st.memberName,
            text = "suggested '${track.title}' — waiting approval",
            tsMs = serverNowMs(),
            isMine = true,
            kind = "system",
            songTrack = track,
            requestId = cid
        )
        prependReactionAndCache(note)
        scope.launch {
            val ok = publishEvent(st.roomCode, mqttEventsTopic(st.roomCode), payload, qos1 = true)
            if (!ok) {
                mainHandler.post {
                    Toast.makeText(ctx, "Suggestion failed to send — check internet", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun enqueuePendingRequest(
        current: List<PartySongRequest>,
        incoming: PartySongRequest
    ): List<PartySongRequest> {
        val dup = current.any {
            it.id == incoming.id ||
                (it.track.title.equals(incoming.track.title, true) &&
                    it.sender.equals(incoming.sender, true))
        }
        if (dup) return current
        return (current + incoming).takeLast(24)
    }

    fun approveRequest(requestId: String, addToQueueOnly: Boolean = false) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        val updatedChat = st.reactions.filterNot { it.requestId == requestId && it.kind == "song_request" }
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId },
            reactions = updatedChat
        )
        scope.launch {
            val resolved = resolveTrackGuaranteed(req.track)
            val actionWord = if (addToQueueOnly) "added '${resolved.title}' to playlist" else "approved & played '${resolved.title}'"
            publishReactionPayload(st.roomCode, st.memberName, "✓ $actionWord (by ${req.sender})", kind = "system")
            mainHandler.post {
                Toast.makeText(ctx, "✓ $actionWord", Toast.LENGTH_SHORT).show()
                if (addToQueueOnly) MusicPlayerController.addToQueue(ctx, resolved)
                else MusicPlayerController.playSingleTrack(ctx, resolved)
            }
        }
    }

    fun rejectRequest(requestId: String) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        val updatedChat = st.reactions.filterNot { it.requestId == requestId && it.kind == "song_request" }
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId },
            reactions = updatedChat
        )
        appContext?.let { ctx ->
            mainHandler.post {
                Toast.makeText(ctx, "Declined '${req.track.title}'", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun onHostPlaybackChanged(force: Boolean = false) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        broadcastHostState(force = force)
    }

    private fun startRealtimeTransports(code: String, isHost: Boolean, sessionId: String, memberName: String) {
        PartyMqttTransport.start(
            roomCode = code,
            selfPeerId = devicePeerId,
            onMessage = { topic, payloadStr ->
                handleIncomingJsonPayload(payloadStr, silentToast = false)
            },
            onConnectionChanged = { brokerCount ->
                val cur = _roomState.value
                if (cur.active && cur.roomCode == code) {
                    val isConn = brokerCount > 0
                    _roomState.value = cur.copy(
                        connected = isConn,
                        connectedBrokers = brokerCount,
                        reconnecting = !isConn,
                        statusText = when {
                            !isConn -> "Reconnecting to #$code..."
                            cur.isHost -> "Live #$code • Ready"
                            cur.syncedTrackTitle.isNotBlank() -> "Listening with ${cur.hostName} • ${cur.syncedTrackTitle}"
                            else -> "Connected to Party #$code"
                        }
                    )
                    if (isConn) {
                        scope.launch {
                            publishPresence(code, isJoin = false)
                            if (cur.isHost) broadcastHostState(force = true)
                            else {
                                requestHistoryFromRoom(code)
                                sendSyncPing(code)
                            }
                        }
                    }
                }
            }
        )
        // Secondary low-rate ntfy fallback only if MQTT brokers drop to 0
        startNtfyResilientPollFallback(code)
    }

    private fun startHostHeartbeat() {
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = scope.launch {
            while (_roomState.value.active && _roomState.value.isHost) {
                delay(4_500L)
                if (MusicPlayerController.state.value.currentTrack != null) {
                    broadcastHostState(force = false)
                }
            }
        }
    }

    private fun startPresenceLoop(code: String) {
        presenceJob?.cancel()
        presenceJob = scope.launch {
            while (_roomState.value.active && _roomState.value.roomCode == code) {
                delay(15_000L)
                if (_roomState.value.active && _roomState.value.roomCode == code) {
                    publishPresence(code, isJoin = false)
                    pruneStaleParticipants()
                }
            }
        }
    }

    private fun startGuestSyncPingLoop(code: String) {
        syncPingJob?.cancel()
        syncPingJob = scope.launch {
            delay(1_200L)
            while (_roomState.value.active && !_roomState.value.isHost && _roomState.value.roomCode == code) {
                if (MusicPlayerController.state.value.currentTrack != null) {
                    sendSyncPing(code)
                }
                delay(6_500L)
            }
        }
    }

    private fun startNtfyResilientPollFallback(code: String) {
        ntfyPollJob?.cancel()
        ntfyPollJob = scope.launch {
            while (_roomState.value.active && _roomState.value.roomCode == code) {
                delay(12_000L)
                if (PartyMqttTransport.connectedBrokerCount() == 0) {
                    pollNtfySnapshot(code, sinceWindow = "90s")
                }
            }
        }
    }

    private fun publishPresence(code: String, isJoin: Boolean) {
        val st = _roomState.value
        if (!st.active || st.roomCode != code) return
        val obj = JSONObject().apply {
            put("type", "presence")
            put("room", code)
            put("senderId", devicePeerId)
            put("sessionId", st.memberSessionId.ifBlank { devicePeerId })
            put("sender", st.memberName)
            put("isHost", st.isHost)
            put("join", isJoin)
            put("sentAtMs", serverNowMs())
        }
        PartyMqttTransport.publish(mqttEventsTopic(code), obj.toString(), retain = false, qos1 = false)
    }

    private fun requestHistoryFromRoom(code: String) {
        val st = _roomState.value
        if (!st.active || st.roomCode != code) return
        val obj = JSONObject().apply {
            put("type", "history_req")
            put("room", code)
            put("senderId", devicePeerId)
            put("sessionId", st.memberSessionId.ifBlank { devicePeerId })
            put("sender", st.memberName)
            put("sentAtMs", serverNowMs())
        }
        PartyMqttTransport.publish(mqttEventsTopic(code), obj.toString(), retain = false, qos1 = false)
    }

    private fun pruneStaleParticipants() {
        val cur = _roomState.value
        val now = System.currentTimeMillis()
        val kept = cur.participants.filter {
            it.sessionId == cur.memberSessionId || it.isHost || (now - it.lastSeenMs) < 55_000L
        }
        if (kept.size != cur.participants.size) {
            _roomState.value = cur.copy(
                participants = kept,
                membersSeen = kept.map { it.name }.toSet()
            )
        }
    }

    private fun upsertParticipant(sessionId: String, name: String, isHost: Boolean) {
        if (name.isBlank()) return
        val sid = sessionId.ifBlank { name.lowercase() }
        val cur = _roomState.value
        val now = System.currentTimeMillis()
        val existingIdx = cur.participants.indexOfFirst { it.sessionId == sid }
        val next = cur.participants.toMutableList()
        val updated = PartyParticipant(sid, name.take(22), isHost, now)
        if (existingIdx >= 0) next[existingIdx] = updated else next.add(updated)
        _roomState.value = cur.copy(
            participants = next,
            membersSeen = next.map { it.name }.toSet()
        )
    }

    private fun sendSyncPing(code: String) {
        val st = _roomState.value
        if (!st.active || st.isHost || st.roomCode != code) return
        val cid = "sp_${devicePeerId}_${SystemClock.elapsedRealtime()}"
        val obj = JSONObject().apply {
            put("type", "sync_ping")
            put("room", code)
            put("senderId", devicePeerId)
            put("cid", cid)
            put("t0", SystemClock.elapsedRealtime())
        }
        scope.launch { publishEvent(code, mqttSyncTopic(code), obj) }
    }

    private fun encodeTrackJson(tr: MusicTrack, compact: Boolean = false): JSONObject {
        val candidateUrl = tr.bestPlayableUrl().takeIf {
            it.startsWith("http", true) &&
                !tr.id.startsWith("yt_") &&
                !it.contains("googlevideo.com", true) &&
                (!compact || it.length <= 220)
        }.orEmpty()
        return JSONObject().apply {
            put("id", tr.id)
            put("title", tr.title.take(96))
            put("artist", tr.artist.take(72))
            if (!compact && tr.album.isNotBlank()) put("album", tr.album.take(64))
            put("dur", tr.durationSec)
            if (tr.imageUrl.isNotBlank() && tr.imageUrl.length <= 240) put("img", tr.imageUrl)
            if (tr.youtubeUrl.isNotBlank()) {
                val ytShort = tr.youtubeUrl.substringAfter("v=").substringBefore("&").take(11)
                if (ytShort.length == 11) put("yt", "https://youtu.be/$ytShort")
                else put("yt", tr.youtubeUrl.take(120))
            }
            if (candidateUrl.isNotBlank()) put("url", candidateUrl)
            put("stag", tr.sourceTag.take(16))
        }
    }

    private fun encodeBoundedQueueWindow(
        queue: List<MusicTrack>,
        currentIndex: Int,
        maxJsonBytes: Int = 2100
    ): Pair<JSONArray, Int> {
        if (queue.isEmpty()) return JSONArray() to 0
        val maxWindow = 10
        val start = if (queue.size <= maxWindow) 0 else (currentIndex - 1).coerceIn(0, queue.size - maxWindow)
        val end = (start + maxWindow).coerceAtMost(queue.size)
        val arr = JSONArray()
        var approxBytes = 2
        for (i in start until end) {
            val obj = encodeTrackJson(queue[i], compact = true)
            val entryBytes = obj.toString().toByteArray(Charsets.UTF_8).size + 1
            if (arr.length() > 0 && approxBytes + entryBytes > maxJsonBytes && i > currentIndex) break
            arr.put(obj)
            approxBytes += entryBytes
        }
        val relIdx = (currentIndex - start).coerceIn(0, (arr.length() - 1).coerceAtLeast(0))
        return arr to relIdx
    }

    private fun broadcastHostState(force: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost || st.roomCode.length != 4) return
        val pb = MusicPlayerController.state.value
        val tr = pb.currentTrack
        val livePosMs = MusicPlayerController.exactLivePositionMs()
        val key = "${tr?.id.orEmpty()}|${pb.isPlaying}|${livePosMs / 4000L}|${pb.queue.size}|${pb.currentIndex}|${st.liveAudioAllowed}|${st.djOpen}"
        val nowLocal = System.currentTimeMillis()
        if (!force && key == lastBroadcastKey && nowLocal - lastBroadcastAtMs < 3_800L) return
        lastBroadcastKey = key
        lastBroadcastAtMs = nowLocal
        val nextSeq = seqGenerator.incrementAndGet()
        val sentServerMs = serverNowMs()

        val (queueArr, relIdx) = encodeBoundedQueueWindow(pb.queue, pb.currentIndex, maxJsonBytes = 2000)
        val payload = JSONObject().apply {
            put("type", "state")
            put("room", st.roomCode)
            put("epoch", activeRoomEpoch)
            put("senderId", devicePeerId)
            put("sessionId", st.memberSessionId)
            put("hostName", st.hostName.ifBlank { st.memberName })
            put("djOpen", st.djOpen)
            put("liveAudioAllowed", st.liveAudioAllowed)
            put("seq", nextSeq)
            put("isPlaying", pb.isPlaying)
            put("posMs", livePosMs)
            put("sentAtMs", sentServerMs)
            put("queueIdx", relIdx)
            if (queueArr.length() > 0) put("queue", queueArr)
            if (tr != null) put("track", encodeTrackJson(tr, compact = true))
        }
        var bodyStr = payload.toString()
        while (bodyStr.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES && queueArr.length() > 1) {
            queueArr.remove(queueArr.length() - 1)
            payload.put("queue", queueArr)
            payload.put("queueIdx", relIdx.coerceAtMost(queueArr.length() - 1))
            bodyStr = payload.toString()
        }

        scope.launch {
            val ok = PartyMqttTransport.publish(mqttStateTopic(st.roomCode), bodyStr, retain = true, qos1 = false)
            if (ok) {
                _roomState.value = _roomState.value.copy(
                    connected = true,
                    syncedTrackTitle = tr?.title.orEmpty(),
                    syncedArtist = tr?.artist.orEmpty(),
                    syncedTrackImg = tr?.imageUrl.orEmpty(),
                    syncedIsPlaying = pb.isPlaying,
                    syncedQueue = pb.queue,
                    syncedQueueIndex = pb.currentIndex,
                    statusText = if (tr != null) "Live #${st.roomCode} • ${tr.title}" else "Live #${st.roomCode} • Pick a song"
                )
            }
        }
    }

    private fun pollNtfySnapshot(code: String, sinceWindow: String = "90s"): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${ntfyTopicForCode(code)}/json?poll=1&since=$sinceWindow"
            val req = Request.Builder().url(url).build()
            val body = NetClient.fastHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                resp.body?.string().orEmpty()
            }
            var got = false
            for (line in body.lines()) {
                if (line.isBlank()) continue
                val outer = runCatching { JSONObject(line) }.getOrNull() ?: continue
                if (outer.optString("event") != "message") continue
                val evId = outer.optString("id")
                if (evId.isNotBlank() && !seenEventIds.add(evId)) continue
                val msg = outer.optString("message").trim()
                if (msg.startsWith("{")) {
                    handleIncomingJsonPayload(msg, silentToast = true)
                    got = true
                }
            }
            got
        }.getOrDefault(false)
    }

    private fun handleIncomingJsonPayload(rawJson: String, silentToast: Boolean) {
        val payload = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return
        val cur = _roomState.value
        if (!cur.active || payload.optString("room") != cur.roomCode) return

        val senderId = payload.optString("senderId")
        val isMine = senderId == devicePeerId
        val type = payload.optString("type")

        // State updates & sync pings apply without clientId dedup blocking newer packets
        if (type == "state") {
            if (!cur.isHost && !isMine) applyParsedStatePacket(payload)
            return
        }

        val clientId = payload.optString("clientId")
        if (clientId.isNotBlank() && !seenEventIds.add(clientId)) return

        val senderSession = payload.optString("sessionId", senderId)
        val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }

        when (type) {
            "presence" -> {
                upsertParticipant(senderSession, senderName, payload.optBoolean("isHost", false))
                if (cur.isHost && !isMine && payload.optBoolean("join", false)) {
                    broadcastHostState(force = true)
                    publishPresence(cur.roomCode, isJoin = false)
                }
            }
            "leave" -> {
                val leftMsg = payload.optString("text", "left the party")
                val latest = _roomState.value
                val kept = latest.participants.filterNot { it.sessionId == senderSession }
                _roomState.value = latest.copy(
                    participants = kept,
                    membersSeen = kept.map { it.name }.toSet()
                )
                if (!isMine && leftMsg.isNotBlank()) {
                    prependReactionAndCache(
                        PartyReactionEvent(
                            id = clientId.ifBlank { "lv_${senderSession}_${System.currentTimeMillis()}" },
                            sender = senderName,
                            text = leftMsg,
                            tsMs = payload.optLong("sentAtMs", serverNowMs()),
                            isMine = false,
                            kind = "system",
                            senderSessionId = senderSession
                        )
                    )
                }
            }
            "msg_ack" -> {
                val targetId = payload.optString("msgId")
                if (targetId.isNotBlank() && !isMine) {
                    updateReactionDeliveryState(targetId, "delivered")
                }
            }
            "history_req" -> {
                if (!isMine && cur.reactions.isNotEmpty()) {
                    val chatItems = cur.reactions.filter { it.kind == "chat" }.take(30).asReversed()
                    if (chatItems.isNotEmpty()) {
                        val arr = JSONArray()
                        for (ev in chatItems) {
                            arr.put(JSONObject().apply {
                                put("id", ev.id)
                                put("sender", ev.sender)
                                put("sid", ev.senderSessionId)
                                put("text", ev.text)
                                put("ts", ev.tsMs)
                                if (ev.replyToSender.isNotBlank()) put("rs", ev.replyToSender)
                                if (ev.replyToText.isNotBlank()) put("rt", ev.replyToText)
                            })
                        }
                        val resp = JSONObject().apply {
                            put("type", "history_sync")
                            put("room", cur.roomCode)
                            put("senderId", devicePeerId)
                            put("to", senderId)
                            put("items", arr)
                        }
                        scope.launch { PartyMqttTransport.publish(mqttEventsTopic(cur.roomCode), resp.toString()) }
                    }
                }
            }
            "history_sync" -> {
                if (payload.optString("to") == devicePeerId || payload.optString("to").isBlank()) {
                    val arr = payload.optJSONArray("items") ?: return
                    val restored = mutableListOf<PartyReactionEvent>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").ifBlank { continue }
                        val sid = o.optString("sid")
                        val ev = PartyReactionEvent(
                            id = id,
                            sender = o.optString("sender", "Friend"),
                            text = o.optString("text"),
                            tsMs = o.optLong("ts", serverNowMs()),
                            isMine = sid.isNotBlank() && sid == cur.memberSessionId,
                            kind = "chat",
                            senderSessionId = sid,
                            deliveryState = "delivered",
                            replyToSender = o.optString("rs"),
                            replyToText = o.optString("rt")
                        )
                        restored.add(ev)
                    }
                    mergeRestoredHistory(restored)
                }
            }
            "sync_ping" -> {
                if (cur.isHost && !isMine) {
                    val reply = JSONObject().apply {
                        put("type", "sync_pong")
                        put("room", cur.roomCode)
                        put("senderId", devicePeerId)
                        put("to", senderId)
                        put("cid", payload.optString("cid"))
                        put("t0", payload.optLong("t0", 0L))
                        put("trackId", MusicPlayerController.state.value.currentTrack?.id.orEmpty())
                        put("isPlaying", MusicPlayerController.state.value.isPlaying)
                        put("posMs", MusicPlayerController.exactLivePositionMs())
                        put("epoch", activeRoomEpoch)
                        put("seq", seqGenerator.incrementAndGet())
                    }
                    scope.launch { publishEvent(cur.roomCode, mqttSyncTopic(cur.roomCode), reply) }
                }
            }
            "sync_pong" -> {
                if (!cur.isHost && payload.optString("to") == devicePeerId) {
                    val t0 = payload.optLong("t0", 0L)
                    val rtt = if (t0 > 0L) (SystemClock.elapsedRealtime() - t0).coerceIn(10L, 3_000L) else 80L
                    val oneWay = rtt / 2L
                    val playing = payload.optBoolean("isPlaying", false)
                    val rawPos = payload.optLong("posMs", 0L)
                    val targetPos = if (playing) rawPos + oneWay else rawPos
                    val pingTrackId = payload.optString("trackId")
                    val localTrack = MusicPlayerController.state.value.currentTrack
                    if (localTrack != null && (pingTrackId.isBlank() || localTrack.id == pingTrackId || cur.syncedTrackTitle.equals(localTrack.title, true))) {
                        val drift = MusicPlayerController.applyPartyDriftCorrection(appContext ?: return, targetPos)
                        _roomState.value = _roomState.value.copy(
                            connected = true,
                            rttMs = rtt.toInt(),
                            syncOffsetMs = drift
                        )
                    }
                }
            }
            "rtc" -> {
                if (!isMine && cur.liveAudioJoined) {
                    payload.optJSONObject("signal")?.let { PartyLiveAudioBridge.onRemoteSignal(it) }
                }
            }
            "reaction" -> {
                upsertParticipant(senderSession, senderName, isHost = senderName.equals(cur.hostName, true) && cur.isHost == false)
                val text = payload.optString("text")
                val kind = payload.optString(
                    "kind",
                    if (text.contains("joined", true) || text.contains("left", true) || text.contains("ended", true) || text.startsWith("✓")) "system" else "chat"
                )
                val ts = payload.optLong("sentAtMs", serverNowMs())
                val evId = clientId.ifBlank { "${ts}_$senderId" }
                val ev = PartyReactionEvent(
                    id = evId,
                    sender = senderName,
                    text = text,
                    tsMs = ts,
                    isMine = isMine,
                    kind = kind,
                    senderSessionId = senderSession,
                    deliveryState = "delivered",
                    replyToSender = payload.optString("replySender"),
                    replyToText = payload.optString("replyText")
                )
                prependReactionAndCache(ev)

                if (!isMine && kind == "chat") {
                    // Send instant ACK so Laptop/Sender turns ✓ into ✓✓ Delivered!
                    val ack = JSONObject().apply {
                        put("type", "msg_ack")
                        put("room", cur.roomCode)
                        put("senderId", devicePeerId)
                        put("msgId", evId)
                        put("sentAtMs", serverNowMs())
                    }
                    PartyMqttTransport.publish(mqttEventsTopic(cur.roomCode), ack.toString(), retain = false, qos1 = false)
                }
                if (cur.isHost && !isMine && (text.contains("joined", true) || text.contains("synced", true))) {
                    broadcastHostState(force = true)
                }
                if (!silentToast && !isMine && kind == "chat" && text.isNotBlank()) {
                    mainHandler.post {
                        appContext?.let { ctx ->
                            if (MusicThemeManager.isPartyNotificationsEnabled(ctx)) {
                                Toast.makeText(ctx, "$senderName: $text", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            "request" -> {
                upsertParticipant(senderSession, senderName, isHost = false)
                val trJson = payload.optJSONObject("track") ?: return
                val queueOnly = payload.optBoolean("queueOnly", false)
                val ts = payload.optLong("sentAtMs", serverNowMs())
                val reqTrack = decodeTrackJson(trJson)
                val reqId = clientId.ifBlank { "${ts}_$senderId" }
                val latest = _roomState.value
                if (latest.isHost && !isMine) {
                    if (latest.djOpen) {
                        scope.launch {
                            val resolved = resolveTrackGuaranteed(reqTrack)
                            publishReactionPayload(
                                latest.roomCode,
                                latest.memberName,
                                "⚡ Auto-approved '${resolved.title}' (by $senderName)",
                                kind = "system"
                            )
                            appContext?.let { ctx ->
                                mainHandler.post {
                                    Toast.makeText(ctx, "Playing '$senderName' suggestion: ${resolved.title}", Toast.LENGTH_SHORT).show()
                                    if (queueOnly) MusicPlayerController.addToQueue(ctx, resolved)
                                    else MusicPlayerController.playSingleTrack(ctx, resolved)
                                }
                            }
                        }
                    } else {
                        val reqObj = PartySongRequest(id = reqId, sender = senderName, track = reqTrack, tsMs = ts)
                        val updatedPending = enqueuePendingRequest(latest.pendingRequests, reqObj)
                        val cardEv = PartyReactionEvent(
                            id = "card_$reqId",
                            sender = senderName,
                            text = "suggested a track",
                            tsMs = ts,
                            isMine = false,
                            kind = "song_request",
                            senderSessionId = senderSession,
                            songTrack = reqTrack,
                            requestId = reqObj.id
                        )
                        _roomState.value = latest.copy(pendingRequests = updatedPending)
                        prependReactionAndCache(cardEv)
                        if (!silentToast) {
                            mainHandler.post {
                                appContext?.let { ctx ->
                                    Toast.makeText(ctx, "$senderName suggested '${reqTrack.title}'", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun prependReactionAndCache(ev: PartyReactionEvent) {
        val cur = _roomState.value
        val existingIdx = cur.reactions.indexOfFirst { it.id == ev.id }
        val next = if (existingIdx >= 0) {
            cur.reactions.mapIndexed { i, old -> if (i == existingIdx) ev.copy(isMine = old.isMine || ev.isMine) else old }
        } else {
            (listOf(ev) + cur.reactions).sortedByDescending { it.tsMs }.take(80)
        }
        _roomState.value = cur.copy(reactions = next)
        appContext?.let { saveCachedHistory(it, cur.roomCode, next) }
    }

    private fun mergeRestoredHistory(items: List<PartyReactionEvent>) {
        if (items.isEmpty()) return
        val cur = _roomState.value
        val byId = LinkedHashMap<String, PartyReactionEvent>()
        cur.reactions.forEach { byId[it.id] = it }
        items.forEach { item ->
            if (!byId.containsKey(item.id)) byId[item.id] = item
        }
        val merged = byId.values.sortedByDescending { it.tsMs }.take(80)
        _roomState.value = cur.copy(reactions = merged)
        appContext?.let { saveCachedHistory(it, cur.roomCode, merged) }
    }

    private fun saveCachedHistory(context: Context, roomCode: String, list: List<PartyReactionEvent>) {
        if (roomCode.length != 4) return
        val arr = JSONArray()
        list.filter { it.kind == "chat" }.take(45).forEach { ev ->
            arr.put(JSONObject().apply {
                put("id", ev.id)
                put("sender", ev.sender)
                put("sid", ev.senderSessionId)
                put("text", ev.text)
                put("ts", ev.tsMs)
                put("mine", ev.isMine)
                put("dlv", ev.deliveryState)
                put("rs", ev.replyToSender)
                put("rt", ev.replyToText)
            })
        }
        context.getSharedPreferences(PREFS_CHAT_CACHE, Context.MODE_PRIVATE).edit()
            .putString("room_$roomCode", arr.toString())
            .apply()
    }

    private fun loadCachedHistory(context: Context, roomCode: String, mySessionId: String): List<PartyReactionEvent> {
        val raw = context.getSharedPreferences(PREFS_CHAT_CACHE, Context.MODE_PRIVATE)
            .getString("room_$roomCode", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<PartyReactionEvent>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sid = o.optString("sid")
                out.add(
                    PartyReactionEvent(
                        id = o.optString("id"),
                        sender = o.optString("sender", "Friend"),
                        text = o.optString("text"),
                        tsMs = o.optLong("ts", System.currentTimeMillis()),
                        isMine = o.optBoolean("mine", false) || (sid.isNotBlank() && sid == mySessionId),
                        kind = "chat",
                        senderSessionId = sid,
                        deliveryState = o.optString("dlv", "delivered"),
                        replyToSender = o.optString("rs"),
                        replyToText = o.optString("rt")
                    )
                )
            }
            out.sortedByDescending { it.tsMs }.take(60)
        }.getOrDefault(emptyList())
    }

    private fun decodeTrackJson(trackJson: JSONObject): MusicTrack {
        val rawId = trackJson.optString("id")
        val rawTitle = trackJson.optString("title", trackJson.optString("t"))
        val rawArtist = trackJson.optString("artist", trackJson.optString("a"))
        val rawAlbum = trackJson.optString("album", trackJson.optString("alb"))
        val rawDur = trackJson.optInt("dur", trackJson.optInt("d", 0))
        val rawImg = trackJson.optString("img")
        val rawYt = trackJson.optString("yt", trackJson.optString("y"))
        val expandedYt = when {
            rawYt.contains("youtu.be/", true) ->
                "https://www.youtube.com/watch?v=${rawYt.substringAfterLast("/").substringBefore("?").take(11)}"
            rawYt.isNotBlank() -> rawYt
            rawId.startsWith("yt_") && rawId.length >= 14 ->
                "https://www.youtube.com/watch?v=${rawId.removePrefix("yt_").take(11)}"
            else -> ""
        }
        val streamUrl = trackJson.optString("url", trackJson.optString("u"))
        return MusicTrack(
            id = rawId.ifBlank { "party_${rawTitle.hashCode()}" },
            title = rawTitle,
            artist = rawArtist,
            album = rawAlbum,
            durationSec = rawDur,
            imageUrl = rawImg,
            youtubeUrl = expandedYt,
            streamUrl320 = streamUrl,
            streamUrl160 = streamUrl,
            streamUrl96 = streamUrl,
            sourceTag = trackJson.optString("stag", trackJson.optString("st", "Party"))
        )
    }

    private fun decodeQueueArray(arr: JSONArray?): List<MusicTrack> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = mutableListOf<MusicTrack>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val t = decodeTrackJson(obj)
            if (t.title.isNotBlank()) out.add(t)
        }
        return out
    }

    private fun applyParsedStatePacket(payload: JSONObject) {
        val cur = _roomState.value
        if (!cur.active || cur.isHost) return
        val epoch = payload.optLong("epoch", 0L)
        val seq = payload.optLong("seq", payload.optLong("sentAtMs", 0L))
        val (accept, updated) = shouldAcceptStatePacket(lastAppliedEpoch, lastAppliedSeq, epoch, seq)
        if (!accept) return
        lastAppliedEpoch = updated.first
        lastAppliedSeq = updated.second

        val hostName = payload.optString("hostName", "Host").ifBlank { "Host" }
        val hostSid = payload.optString("sessionId", "host_${cur.roomCode}")
        upsertParticipant(hostSid, hostName, isHost = true)

        val djOpen = payload.optBoolean("djOpen", false)
        val liveAudioAllowed = payload.optBoolean("liveAudioAllowed", payload.optBoolean("voiceEnabled", cur.liveAudioAllowed))
        val isPlaying = payload.optBoolean("isPlaying", false)
        val rawPosMs = payload.optLong("posMs", 0L)
        val sentAt = payload.optLong("sentAtMs", serverNowMs())
        val targetPosMs = computeLatencyCompensatedTargetPosMs(
            remotePosMs = rawPosMs,
            isPlaying = isPlaying,
            remoteSentServerMs = sentAt,
            localServerNowMs = serverNowMs(),
            oneWayRttMs = if (cur.rttMs > 0) (cur.rttMs / 2L) else null
        )

        val queueList = decodeQueueArray(payload.optJSONArray("queue"))
        val queueIdx = payload.optInt("queueIdx", 0).coerceIn(0, (queueList.size - 1).coerceAtLeast(0))

        val trackJson = payload.optJSONObject("track")
        if (trackJson == null || trackJson.optString("title", trackJson.optString("t")).isBlank()) {
            _roomState.value = _roomState.value.copy(
                hostName = hostName,
                djOpen = djOpen,
                liveAudioAllowed = liveAudioAllowed,
                connected = true,
                syncedQueue = if (queueList.isNotEmpty()) queueList else _roomState.value.syncedQueue,
                syncedQueueIndex = queueIdx,
                statusText = "Joined #${cur.roomCode} • Host idle"
            )
            if (!liveAudioAllowed && _roomState.value.liveAudioJoined) leaveLiveAudio()
            return
        }
        val remoteTrack = decodeTrackJson(trackJson)
        val effectiveQueue = if (queueList.isNotEmpty()) queueList else listOf(remoteTrack)
        _roomState.value = _roomState.value.copy(
            hostName = hostName,
            djOpen = djOpen,
            liveAudioAllowed = liveAudioAllowed,
            connected = true,
            syncedTrackTitle = remoteTrack.title,
            syncedArtist = remoteTrack.artist,
            syncedTrackImg = remoteTrack.imageUrl,
            syncedIsPlaying = isPlaying,
            syncedQueue = effectiveQueue,
            syncedQueueIndex = queueIdx,
            statusText = "Listening with $hostName • ${remoteTrack.title}"
        )
        if (!liveAudioAllowed && _roomState.value.liveAudioJoined) leaveLiveAudio()
        applyRemotePlaybackState(remoteTrack, effectiveQueue, queueIdx, targetPosMs, isPlaying)
    }

    private suspend fun resolveTrackGuaranteed(track: MusicTrack): MusicTrack {
        val candidate = if (track.youtubeUrl.isBlank() && track.id.startsWith("yt_") && track.id.length > 3) {
            track.copy(youtubeUrl = "https://www.youtube.com/watch?v=${track.id.removePrefix("yt_").take(11)}")
        } else track
        if (candidate.bestPlayableUrl().isNotBlank() && !candidate.id.startsWith("yt_")) return candidate
        val direct = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(candidate) }.getOrNull()
        if (direct != null && direct.bestPlayableUrl().isNotBlank()) return direct

        val saavnMatch = runCatching {
            MusicRepository.searchJioSaavnMatch(candidate.title, candidate.artist)
        }.getOrNull()
        if (saavnMatch != null && saavnMatch.bestPlayableUrl().isNotBlank()) {
            return saavnMatch.copy(
                imageUrl = saavnMatch.imageUrl.ifBlank { candidate.imageUrl },
                youtubeUrl = candidate.youtubeUrl.ifBlank { saavnMatch.youtubeUrl }
            )
        }

        val ytCand = runCatching {
            YouTubeNewPipeSource.searchSongs("${candidate.title} ${candidate.artist.substringBefore(",")}".trim(), 3)
                .firstOrNull()
        }.getOrNull()
        if (ytCand != null) {
            val ytResolved = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(ytCand) }.getOrNull()
            if (ytResolved != null && ytResolved.bestPlayableUrl().isNotBlank()) return ytResolved
        }
        return direct ?: candidate
    }

    private fun applyRemotePlaybackState(
        track: MusicTrack,
        syncedQueue: List<MusicTrack>,
        syncedIdx: Int,
        targetPosMs: Long,
        isPlaying: Boolean
    ) {
        val ctx = appContext ?: return
        val localSt = MusicPlayerController.state.value
        val curLocal = localSt.currentTrack
        val sameTrack = curLocal != null && (
            curLocal.id == track.id ||
                (curLocal.title.equals(track.title, true) &&
                    curLocal.artist.substringBefore(",").trim().equals(track.artist.substringBefore(",").trim(), true))
            )

        val sig = "${track.id}|${track.title.lowercase()}"
        if (!sameTrack) {
            pendingSyncTargetPosMs = targetPosMs
            pendingSyncShouldPlay = isPlaying
            pendingSyncedQueue = syncedQueue
            pendingSyncedIndex = syncedIdx
            if (resolvingTrackSignature == sig) return
            resolvingTrackSignature = sig
            val token = remoteSyncToken.incrementAndGet()
            val resolveStartedMs = SystemClock.elapsedRealtime()
            scope.launch {
                try {
                    val resolved = resolveTrackGuaranteed(track)
                    if (remoteSyncToken.get() != token) return@launch
                    val latestPos = pendingSyncTargetPosMs
                    val latestPlay = pendingSyncShouldPlay
                    val latestQueue = pendingSyncedQueue
                    val latestIdx = pendingSyncedIndex
                    val resolveDelayMs = if (latestPlay) {
                        (SystemClock.elapsedRealtime() - resolveStartedMs).coerceIn(0L, 15_000L)
                    } else 0L
                    val finalPosMs = (latestPos + resolveDelayMs).coerceAtLeast(0L)
                    mainHandler.post {
                        if (remoteSyncToken.get() == token && _roomState.value.active) {
                            MusicPlayerController.applyPartySyncState(
                                ctx, resolved, finalPosMs, latestPlay,
                                syncedQueue = latestQueue, syncedIndex = latestIdx
                            )
                            sendSyncPing(_roomState.value.roomCode)
                        }
                    }
                } finally {
                    if (resolvingTrackSignature == sig) resolvingTrackSignature = ""
                }
            }
        } else {
            resolvingTrackSignature = ""
            if (syncedQueue.isNotEmpty()) MusicPlayerController.syncPartyQueueOnly(syncedQueue)
            mainHandler.post {
                val curPlayback = MusicPlayerController.state.value
                val hasActiveItem = curPlayback.currentTrack != null
                if (curPlayback.isPlaying != isPlaying || !hasActiveItem) {
                    MusicPlayerController.applyPartySyncPlayPause(ctx, isPlaying, targetPosMs)
                } else {
                    val drift = MusicPlayerController.applyPartyDriftCorrection(ctx, targetPosMs)
                    _roomState.value = _roomState.value.copy(syncOffsetMs = drift)
                }
            }
        }
    }

    private fun publishReactionPayload(
        code: String,
        sender: String,
        text: String,
        kind: String = "chat",
        clientId: String = "",
        replySender: String = "",
        replyText: String = ""
    ) {
        val obj = JSONObject().apply {
            put("type", "reaction")
            put("room", code)
            put("senderId", devicePeerId)
            put("sessionId", _roomState.value.memberSessionId)
            put("sender", sender)
            put("text", text)
            put("kind", kind)
            if (clientId.isNotBlank()) put("clientId", clientId)
            if (replySender.isNotBlank()) put("replySender", replySender)
            if (replyText.isNotBlank()) put("replyText", replyText)
            put("sentAtMs", serverNowMs())
        }
        publishEvent(code, mqttEventsTopic(code), obj)
    }

    private fun publishEvent(
        code: String,
        mqttTopic: String,
        obj: JSONObject,
        qos1: Boolean = false,
        onAck: ((Boolean) -> Unit)? = null
    ): Boolean {
        val body = obj.toString()
        val mqttOk = PartyMqttTransport.publish(mqttTopic, body, retain = false, qos1 = qos1, onAck = onAck)
        if (!mqttOk) {
            // Emergency fallback to ntfy only when MQTT is disconnected
            val ntfyOk = runCatching {
                val req = Request.Builder()
                    .url("https://ntfy.sh/${ntfyTopicForCode(code)}")
                    .post(body.toRequestBody("text/plain; charset=utf-8".toMediaTypeOrNull()))
                    .build()
                NetClient.fastHttpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            onAck?.invoke(ntfyOk)
            return ntfyOk
        }
        return true
    }
}
