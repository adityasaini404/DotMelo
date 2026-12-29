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
import kotlin.math.abs
import kotlin.random.Random

data class PartyReactionEvent(
    val id: String,
    val sender: String,
    val text: String,
    val tsMs: Long,
    val isMine: Boolean = false,
    val kind: String = "chat", // "chat" | "system" | "song_request"
    val replyToSender: String = "",
    val replyToText: String = "",
    val songTrack: MusicTrack? = null,
    val requestId: String = ""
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
    val hostName: String = "",
    val connected: Boolean = false,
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
    val membersSeen: Set<String> = emptySet(),
    val pendingRequests: List<PartySongRequest> = emptyList()
)

/**
 * Real-time 4-digit Listening Party Engine (`v1.2+` High-Precision Sync):
 * - Compact `< 3.2 KB` packets strictly within ntfy.sh JSON limits (fixes silent attachments/drops)
 * - Active HTTP Polling for BOTH Host & Guest + Keep-Alive WebSocket (fixes missed Web suggestions)
 * - Monotonic per-epoch sequence + Server HTTP-Date offset + active RTT `sync_ping/sync_pong`
 *   calibration + sub-200ms playback speed micro-catchup (millisecond lock across devices)
 * - WhatsApp/Telegram-grade rich chat events (reply quotes + interactive in-chat Song Request cards)
 */
object PartyRoomManager {

    private const val TOPIC_PREFIX = "dotmelo_party_v1_"
    private const val MAX_NTFY_JSON_BYTES = 3150

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val devicePeerId = UUID.randomUUID().toString().take(8)
    private val remoteSyncToken = AtomicLong(0L)
    private val seqGenerator = AtomicLong(0L)

    private val _roomState = MutableStateFlow(PartyRoomState())
    val roomState: StateFlow<PartyRoomState> = _roomState.asStateFlow()

    private var appContext: Context? = null
    private var webSocket: WebSocket? = null
    private var hostHeartbeatJob: Job? = null
    private var pollFallbackJob: Job? = null
    private var syncPingJob: Job? = null
    private var lastAppliedEpoch: Long = 0L
    private var lastAppliedSeq: Long = 0L
    private var activeRoomEpoch: Long = 0L
    private var lastBroadcastKey: String = ""
    private var lastBroadcastAtMs: Long = 0L

    @Volatile
    private var serverClockOffsetMs: Long = 0L
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>(600, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 550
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

    private fun topicForCode(code: String): String = "${TOPIC_PREFIX}${code.trim()}"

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

    fun createParty(context: Context, hostNickname: String = ""): String {
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val fallbackName = UserVaultManager.ensureInitialized(app).displayName
        val cleanName = hostNickname.trim().ifBlank { fallbackName }.ifBlank { "Host" }.take(18)
        val code = generateFourDigitCode()
        activeRoomEpoch = System.currentTimeMillis() + Random.nextLong(100, 9999)
        seqGenerator.set(0L)
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        lastBroadcastKey = ""
        resolvingTrackSignature = ""
        seenEventIds.clear()

        val curPb = MusicPlayerController.state.value
        val curTr = curPb.currentTrack
        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = true,
            djOpen = false,
            liveAudioAllowed = false,
            memberName = cleanName,
            hostName = cleanName,
            connected = false,
            syncedTrackTitle = curTr?.title.orEmpty(),
            syncedArtist = curTr?.artist.orEmpty(),
            syncedTrackImg = curTr?.imageUrl.orEmpty(),
            syncedIsPlaying = curPb.isPlaying,
            syncedQueue = curPb.queue,
            syncedQueueIndex = curPb.currentIndex,
            statusText = if (curTr != null) "Live #$code • ${curTr.title}" else "Live #$code • Pick any song",
            membersSeen = setOf(cleanName)
        )

        connectWebSocket(code, since = "5s")
        broadcastHostState(force = true)
        startHostHeartbeat()
        startPollFallback(code)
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

        val fallbackName = UserVaultManager.ensureInitialized(app).displayName
        val cleanName = nickname.trim().ifBlank { fallbackName }.ifBlank { "Friend" }.take(18)
        lastAppliedEpoch = 0L
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        resolvingTrackSignature = ""
        seenEventIds.clear()
        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = false,
            memberName = cleanName,
            connected = false,
            statusText = "Joining room #$code...",
            membersSeen = setOf(cleanName)
        )

        scope.launch {
            val found = pollLatestSnapshot(code, sinceWindow = "20m")
            connectWebSocket(code, since = "20s")
            publishReactionPayload(code, cleanName, "joined the party 🎧", kind = "system")
            startPollFallback(code)
            startGuestSyncPingLoop(code)
            sendSyncPing(code)
            mainHandler.post {
                if (found) {
                    onResult?.invoke(true, "Joined Party #$code! Millisecond sync active...")
                } else {
                    _roomState.value = _roomState.value.copy(
                        statusText = "Connected to #$code • Waiting for host..."
                    )
                    onResult?.invoke(true, "Connected to Party #$code!")
                }
            }
        }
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
        scope.launch {
            val found = pollLatestSnapshot(st.roomCode, sinceWindow = "20m")
            sendSyncPing(st.roomCode)
            mainHandler.post { onDone?.invoke(found) }
        }
    }

    fun leaveParty(silent: Boolean = false) {
        val cur = _roomState.value
        if (cur.active && !silent) {
            val msg = if (cur.isHost) "ended the party" else "left the party"
            scope.launch {
                publishReactionPayload(cur.roomCode, cur.memberName, msg, kind = "system")
            }
        }
        leaveLiveAudio()
        remoteSyncToken.incrementAndGet()
        resolvingTrackSignature = ""
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = null
        pollFallbackJob?.cancel()
        pollFallbackJob = null
        syncPingJob?.cancel()
        syncPingJob = null
        runCatching { webSocket?.close(1000, "leave") }
        webSocket = null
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
                if (open) "turned Auto-Approve Suggestions ON ⚡" else "enabled Host Approval Queue 🛡️",
                kind = "system"
            )
        }
        broadcastHostState(force = true)
    }

    fun toggleLiveAudioAllowed(enabled: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(liveAudioAllowed = enabled)
        if (!enabled && st.liveAudioJoined) {
            leaveLiveAudio()
        }
        scope.launch {
            publishReactionPayload(
                st.roomCode,
                st.memberName,
                if (enabled) "unlocked Live Audio Chat 🎙️" else "locked Live Audio Chat 🔒",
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
                scope.launch { postTopicMessage(cur.roomCode, wrapper.toString()) }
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
    }

    fun sendReaction(emojiOrText: String, replyTo: PartyReactionEvent? = null) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) return
        val clean = emojiOrText.trim().take(240)
        if (clean.isBlank()) return
        val now = serverNowMs()
        val cid = "c_${devicePeerId}_${System.currentTimeMillis()}"
        seenEventIds.add(cid)
        val replySender = replyTo?.sender?.take(20).orEmpty()
        val replyText = replyTo?.text?.take(90).orEmpty()
        val localEv = PartyReactionEvent(
            id = cid,
            sender = st.memberName,
            text = clean,
            tsMs = now,
            isMine = true,
            kind = "chat",
            replyToSender = replySender,
            replyToText = replyText
        )
        _roomState.value = st.copy(reactions = (listOf(localEv) + st.reactions).distinctBy { it.id }.take(80))
        scope.launch {
            publishReactionPayload(
                code = st.roomCode,
                sender = st.memberName,
                text = clean,
                kind = "chat",
                clientId = cid,
                replySender = replySender,
                replyText = replyText
            )
        }
    }

    fun suggestOrPlayTrack(track: MusicTrack, addToQueueOnly: Boolean = false) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || st.roomCode.length != 4) return
        if (st.isHost) {
            mainHandler.post {
                if (addToQueueOnly) {
                    MusicPlayerController.addToQueue(ctx, track)
                } else {
                    MusicPlayerController.playSingleTrack(ctx, track)
                }
            }
            return
        }
        val cid = "req_${devicePeerId}_${System.currentTimeMillis()}"
        seenEventIds.add(cid)
        val payload = JSONObject().apply {
            put("type", "request")
            put("room", st.roomCode)
            put("senderId", devicePeerId)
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
        _roomState.value = st.copy(reactions = (listOf(note) + st.reactions).distinctBy { it.id }.take(80))
        scope.launch {
            val ok = postTopicMessage(st.roomCode, payload.toString())
            if (!ok) {
                mainHandler.post {
                    Toast.makeText(ctx, "Suggestion failed to send — check network", Toast.LENGTH_SHORT).show()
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
                if (addToQueueOnly) {
                    MusicPlayerController.addToQueue(ctx, resolved)
                } else {
                    MusicPlayerController.playSingleTrack(ctx, resolved)
                }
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

    private fun startHostHeartbeat() {
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = scope.launch {
            while (_roomState.value.active && _roomState.value.isHost) {
                delay(3_200L)
                if (MusicPlayerController.state.value.currentTrack != null) {
                    broadcastHostState(force = false)
                }
            }
        }
    }

    private fun startPollFallback(code: String) {
        pollFallbackJob?.cancel()
        pollFallbackJob = scope.launch {
            while (_roomState.value.active && _roomState.value.roomCode == code) {
                delay(2_200L)
                // Poll for BOTH Host (catches Web/App suggestions even on half-open WS) AND Guest (catches song changes)
                pollLatestSnapshot(code, sinceWindow = "90s")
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
                delay(6_000L)
            }
        }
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
        scope.launch { postTopicMessage(code, obj.toString()) }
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
            if (arr.length() > 0 && approxBytes + entryBytes > maxJsonBytes && i > currentIndex) {
                break
            }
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
        val key = "${tr?.id.orEmpty()}|${pb.isPlaying}|${livePosMs / 2500L}|${pb.queue.size}|${pb.currentIndex}|${st.liveAudioAllowed}|${st.djOpen}"
        val nowLocal = System.currentTimeMillis()
        if (!force && key == lastBroadcastKey && nowLocal - lastBroadcastAtMs < 2_600L) return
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
        // Strictly enforce <= MAX_NTFY_JSON_BYTES so ntfy.sh never wraps into a file attachment
        var bodyStr = payload.toString()
        while (bodyStr.toByteArray(Charsets.UTF_8).size > MAX_NTFY_JSON_BYTES && queueArr.length() > 1) {
            queueArr.remove(queueArr.length() - 1)
            payload.put("queue", queueArr)
            payload.put("queueIdx", relIdx.coerceAtMost(queueArr.length() - 1))
            bodyStr = payload.toString()
        }

        scope.launch {
            val ok = postTopicMessage(st.roomCode, bodyStr)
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

    private fun connectWebSocket(code: String, since: String = "20s") {
        val url = "wss://ntfy.sh/${topicForCode(code)}/ws?since=$since"
        val req = Request.Builder().url(url).build()
        webSocket = NetClient.wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                _roomState.value = _roomState.value.copy(
                    connected = true,
                    statusText = if (_roomState.value.isHost) {
                        "Live #$code • Share invite link with friends"
                    } else if (_roomState.value.syncedTrackTitle.isNotBlank()) {
                        "Listening with ${_roomState.value.hostName} • ${_roomState.value.syncedTrackTitle}"
                    } else {
                        "Synced to Party #$code"
                    }
                )
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val (parsedState, handled) = parseAndApplyNonStateLine(text)
                if (!handled && parsedState != null) {
                    applyParsedStatePacket(parsedState)
                }
            }

            override fun onClosed(ws: WebSocket, codeClose: Int, reason: String) {
                if (_roomState.value.active && _roomState.value.roomCode == code) {
                    _roomState.value = _roomState.value.copy(connected = false)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val cur = _roomState.value
                if (cur.active && cur.roomCode == code) {
                    _roomState.value = cur.copy(connected = false)
                    scope.launch {
                        delay(3000L)
                        if (_roomState.value.active && _roomState.value.roomCode == code) {
                            connectWebSocket(code, since = "30s")
                        }
                    }
                }
            }
        })
    }

    private fun updateServerClockFromHeaders(resp: Response) {
        val dateHdr = resp.header("Date") ?: return
        runCatching {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val parsed = fmt.parse(dateHdr)?.time ?: return@runCatching
            serverClockOffsetMs = parsed - System.currentTimeMillis()
        }
    }

    private fun pollLatestSnapshot(code: String, sinceWindow: String = "90s"): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}/json?poll=1&since=$sinceWindow"
            val req = Request.Builder().url(url).build()
            val body = NetClient.httpClient.newCall(req).execute().use { resp ->
                updateServerClockFromHeaders(resp)
                if (!resp.isSuccessful) return@runCatching false
                resp.body?.string().orEmpty()
            }
            var newestState: JSONObject? = null
            var newestEpoch = lastAppliedEpoch
            var newestSeq = lastAppliedSeq
            for (line in body.lines()) {
                if (line.isBlank()) continue
                val (stateObj, _) = parseAndApplyNonStateLine(line, silentToast = true)
                if (stateObj != null) {
                    val ep = stateObj.optLong("epoch", 0L)
                    val sq = stateObj.optLong("seq", stateObj.optLong("sentAtMs", 0L))
                    val (accept, updated) = shouldAcceptStatePacket(newestEpoch, newestSeq, ep, sq)
                    if (accept) {
                        newestEpoch = updated.first
                        newestSeq = updated.second
                        newestState = stateObj
                    }
                }
            }
            if (newestState != null) {
                applyParsedStatePacket(newestState)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    private fun parseAndApplyNonStateLine(line: String, silentToast: Boolean = false): Pair<JSONObject?, Boolean> {
        val outer = runCatching { JSONObject(line) }.getOrNull() ?: return null to true
        if (outer.optString("event") != "message") return null to true
        val outerTimeSec = outer.optLong("time", 0L)
        if (outerTimeSec > 1_600_000_000L && serverClockOffsetMs == 0L) {
            serverClockOffsetMs = (outerTimeSec * 1000L) - System.currentTimeMillis()
        }

        val evId = outer.optString("id")
        if (evId.isNotBlank() && !seenEventIds.add(evId)) return null to true
        val msgStr = outer.optString("message").trim()
        if (!msgStr.startsWith("{")) return null to true
        val payload = runCatching { JSONObject(msgStr) }.getOrNull() ?: return null to true
        val cur = _roomState.value
        if (!cur.active || payload.optString("room") != cur.roomCode) return null to true

        val senderId = payload.optString("senderId")
        val clientId = payload.optString("clientId")
        if (clientId.isNotBlank() && !seenEventIds.add(clientId)) return null to true

        val type = payload.optString("type")
        val isMine = senderId == devicePeerId

        if (type == "sync_ping") {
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
                scope.launch { postTopicMessage(cur.roomCode, reply.toString()) }
            }
            return null to true
        }

        if (type == "sync_pong") {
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
                    val drift = MusicPlayerController.applyPartyDriftCorrection(appContext ?: return null to true, targetPos)
                    _roomState.value = _roomState.value.copy(
                        connected = true,
                        rttMs = rtt.toInt(),
                        syncOffsetMs = drift
                    )
                }
            }
            return null to true
        }

        if (type == "rtc") {
            if (!isMine && cur.liveAudioJoined) {
                payload.optJSONObject("signal")?.let { PartyLiveAudioBridge.onRemoteSignal(it) }
            }
            return null to true
        }

        if (type == "reaction") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val text = payload.optString("text")
            val kind = payload.optString(
                "kind",
                if (text.contains("joined", true) || text.contains("left", true) || text.contains("ended", true) || text.startsWith("✓")) "system" else "chat"
            )
            val ts = payload.optLong("sentAtMs", serverNowMs())
            val replySender = payload.optString("replySender")
            val replyText = payload.optString("replyText")
            val ev = PartyReactionEvent(
                id = clientId.ifBlank { evId.ifBlank { "${ts}_$senderId" } },
                sender = senderName,
                text = text,
                tsMs = ts,
                isMine = isMine,
                kind = kind,
                replyToSender = replySender,
                replyToText = replyText
            )
            val latest = _roomState.value
            val newReactions = (listOf(ev) + latest.reactions).distinctBy { it.id }.take(80)
            val newMembers = latest.membersSeen + senderName
            _roomState.value = latest.copy(reactions = newReactions, membersSeen = newMembers)
            if (latest.isHost && !isMine && (text.contains("joined", true) || text.contains("synced", true))) {
                broadcastHostState(force = true)
            }
            if (!silentToast && !isMine && kind == "chat" && text.isNotBlank()) {
                mainHandler.post {
                    appContext?.let { ctx ->
                        Toast.makeText(ctx, "$senderName: $text", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            return null to true
        }

        if (type == "request") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val trJson = payload.optJSONObject("track") ?: return null to true
            val queueOnly = payload.optBoolean("queueOnly", false)
            val ts = payload.optLong("sentAtMs", serverNowMs())
            val reqTrack = decodeTrackJson(trJson)
            val reqId = clientId.ifBlank { evId.ifBlank { "${ts}_$senderId" } }
            val latest = _roomState.value
            if (latest.isHost && !isMine) {
                if (latest.djOpen) {
                    // Open DJ Auto-Approve: immediately play/queue without manual confirmation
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
                                Toast.makeText(ctx, "⚡ Playing '$senderName' suggestion: ${resolved.title}", Toast.LENGTH_SHORT).show()
                                if (queueOnly) MusicPlayerController.addToQueue(ctx, resolved)
                                else MusicPlayerController.playSingleTrack(ctx, resolved)
                            }
                        }
                    }
                } else {
                    val reqObj = PartySongRequest(
                        id = reqId,
                        sender = senderName,
                        track = reqTrack,
                        tsMs = ts
                    )
                    val updatedPending = enqueuePendingRequest(latest.pendingRequests, reqObj)
                    val cardEv = PartyReactionEvent(
                        id = "card_$reqId",
                        sender = senderName,
                        text = "suggested a track",
                        tsMs = ts,
                        isMine = false,
                        kind = "song_request",
                        songTrack = reqTrack,
                        requestId = reqObj.id
                    )
                    val updatedChat = (listOf(cardEv) + latest.reactions).distinctBy { it.id }.take(80)
                    _roomState.value = latest.copy(
                        pendingRequests = updatedPending,
                        reactions = updatedChat,
                        membersSeen = latest.membersSeen + senderName
                    )
                    if (!silentToast) {
                        mainHandler.post {
                            appContext?.let { ctx ->
                                Toast.makeText(ctx, "🎵 $senderName suggested '${reqTrack.title}'", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
            return null to true
        }

        if (type == "state") {
            if (cur.isHost || isMine) return null to true
            return payload to false
        }
        return null to true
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
            _roomState.value = cur.copy(
                hostName = hostName,
                djOpen = djOpen,
                liveAudioAllowed = liveAudioAllowed,
                connected = true,
                syncedQueue = if (queueList.isNotEmpty()) queueList else cur.syncedQueue,
                syncedQueueIndex = queueIdx,
                membersSeen = cur.membersSeen + hostName,
                statusText = "Joined #${cur.roomCode} • Host idle"
            )
            if (!liveAudioAllowed && cur.liveAudioJoined) leaveLiveAudio()
            return
        }
        val remoteTrack = decodeTrackJson(trackJson)
        val effectiveQueue = if (queueList.isNotEmpty()) queueList else listOf(remoteTrack)
        _roomState.value = cur.copy(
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
            membersSeen = cur.membersSeen + hostName,
            statusText = "Listening with $hostName • ${remoteTrack.title}"
        )
        if (!liveAudioAllowed && cur.liveAudioJoined) leaveLiveAudio()
        applyRemotePlaybackState(remoteTrack, effectiveQueue, queueIdx, targetPosMs, isPlaying)
    }

    private suspend fun resolveTrackGuaranteed(track: MusicTrack): MusicTrack {
        val candidate = if (track.youtubeUrl.isBlank() && track.id.startsWith("yt_") && track.id.length > 3) {
            track.copy(youtubeUrl = "https://www.youtube.com/watch?v=${track.id.removePrefix("yt_").take(11)}")
        } else {
            track
        }
        if (candidate.bestPlayableUrl().isNotBlank() && !candidate.id.startsWith("yt_")) {
            return candidate
        }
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
            if (resolvingTrackSignature == sig) {
                return
            }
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
                    } else {
                        0L
                    }
                    val finalPosMs = (latestPos + resolveDelayMs).coerceAtLeast(0L)
                    mainHandler.post {
                        if (remoteSyncToken.get() == token && _roomState.value.active) {
                            MusicPlayerController.applyPartySyncState(
                                ctx,
                                resolved,
                                finalPosMs,
                                latestPlay,
                                syncedQueue = latestQueue,
                                syncedIndex = latestIdx
                            )
                            sendSyncPing(_roomState.value.roomCode)
                        }
                    }
                } finally {
                    if (resolvingTrackSignature == sig) {
                        resolvingTrackSignature = ""
                    }
                }
            }
        } else {
            resolvingTrackSignature = ""
            if (syncedQueue.isNotEmpty()) {
                MusicPlayerController.syncPartyQueueOnly(syncedQueue)
            }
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
            put("sender", sender)
            put("text", text)
            put("kind", kind)
            if (clientId.isNotBlank()) put("clientId", clientId)
            if (replySender.isNotBlank()) put("replySender", replySender)
            if (replyText.isNotBlank()) put("replyText", replyText)
            put("sentAtMs", serverNowMs())
        }
        postTopicMessage(code, obj.toString())
    }

    private fun postTopicMessage(code: String, bodyJson: String): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}"
            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody("text/plain; charset=utf-8".toMediaTypeOrNull()))
                .build()
            NetClient.httpClient.newCall(req).execute().use { resp ->
                updateServerClockFromHeaders(resp)
                resp.isSuccessful
            }
        }.getOrDefault(false)
    }
}
