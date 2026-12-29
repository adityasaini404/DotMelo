package com.dotmelo.music.music

import android.content.Context
import android.os.Handler
import android.os.Looper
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
import java.util.Collections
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
    val kind: String = "chat" // "chat" | "system"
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
    val reactions: List<PartyReactionEvent> = emptyList(),
    val membersSeen: Set<String> = emptySet(),
    val pendingRequests: List<PartySongRequest> = emptyList()
)

/**
 * Real-time 4-digit Listening Party engine:
 * - Full Playlist Queue + Active Track + Exact Timestamp Sync (`applyPartySyncState` / `syncPartyQueueOnly`)
 * - Mandatory Host Approval Filter for guest song suggestions (Play Now OR Add to Playlist)
 * - Live Real-Time WebRTC Audio Chat (`PartyLiveAudioBridge`, Host-Gated, background music kept playing)
 * - Optimistic + HTTP-Polled Enhanced Party Chat with 1-tap Clear
 */
object PartyRoomManager {

    private const val TOPIC_PREFIX = "dotmelo_party_v1_"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val devicePeerId = UUID.randomUUID().toString().take(8)
    private val remoteSyncToken = AtomicLong(0L)

    private val _roomState = MutableStateFlow(PartyRoomState())
    val roomState: StateFlow<PartyRoomState> = _roomState.asStateFlow()

    private var appContext: Context? = null
    private var webSocket: WebSocket? = null
    private var hostHeartbeatJob: Job? = null
    private var pollFallbackJob: Job? = null
    private var lastSentSeq: Long = 0L
    private var lastAppliedSeq: Long = 0L
    private var activeRoomEpoch: Long = 0L
    private var lastBroadcastKey: String = ""
    private var lastBroadcastAtMs: Long = 0L
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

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
        "https://adityasaini404.github.io/DotMelo/player.html?party=${code.trim()}"

    fun canUseLiveAudio(state: PartyRoomState): Boolean =
        state.active && (state.isHost || state.liveAudioAllowed)

    fun createParty(context: Context, hostNickname: String = "Host"): String {
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val cleanName = hostNickname.trim().ifBlank { "Host" }.take(18)
        val code = generateFourDigitCode()
        activeRoomEpoch = System.currentTimeMillis()
        lastSentSeq = 0L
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
        nickname: String = "Friend",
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

        val cleanName = nickname.trim().ifBlank { "Friend" }.take(18)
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
            connectWebSocket(code, since = "15s")
            publishReactionPayload(code, cleanName, "joined the party 🎧", kind = "system")
            startPollFallback(code)
            mainHandler.post {
                if (found) {
                    onResult?.invoke(true, "Joined Party #$code! Syncing playlist...")
                } else {
                    _roomState.value = _roomState.value.copy(
                        statusText = "Connected to #$code • Waiting for host song..."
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
        lastAppliedSeq = 0L
        resolvingTrackSignature = ""
        scope.launch {
            val found = pollLatestSnapshot(st.roomCode, sinceWindow = "20m")
            publishReactionPayload(st.roomCode, st.memberName, "synced with room 🎧", kind = "system")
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
        runCatching { webSocket?.close(1000, "leave") }
        webSocket = null
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        _roomState.value = PartyRoomState()
    }

    fun toggleDjOpen(open: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(djOpen = open)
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

    fun sendReaction(emojiOrText: String) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) return
        val clean = emojiOrText.trim().take(180)
        if (clean.isBlank()) return
        val now = System.currentTimeMillis()
        val cid = "c_${devicePeerId}_$now"
        seenEventIds.add(cid)
        val localEv = PartyReactionEvent(
            id = cid,
            sender = st.memberName,
            text = clean,
            tsMs = now,
            isMine = true,
            kind = "chat"
        )
        _roomState.value = st.copy(reactions = (listOf(localEv) + st.reactions).take(60))
        scope.launch {
            publishReactionPayload(st.roomCode, st.memberName, clean, kind = "chat", clientId = cid)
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
        val payload = JSONObject().apply {
            put("type", "request")
            put("room", st.roomCode)
            put("senderId", devicePeerId)
            put("sender", st.memberName)
            put("sentAtMs", System.currentTimeMillis())
            put("track", encodeTrackJson(track))
        }
        scope.launch {
            postTopicMessage(st.roomCode, payload.toString())
            val cid = "req_${devicePeerId}_${System.currentTimeMillis()}"
            val note = PartyReactionEvent(
                id = cid,
                sender = st.memberName,
                text = "suggested '${track.title}' — waiting approval",
                tsMs = System.currentTimeMillis(),
                isMine = true,
                kind = "system"
            )
            val cur = _roomState.value
            _roomState.value = cur.copy(reactions = (listOf(note) + cur.reactions).take(60))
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
        return (current + incoming).takeLast(20)
    }

    fun approveRequest(requestId: String, addToQueueOnly: Boolean = false) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId }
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
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId }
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
                delay(4_500L)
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
                delay(3_800L)
                val st = _roomState.value
                val wsOpen = webSocket != null && st.connected
                // Always poll smoothly if WS isn't connected OR if guest hasn't received playlist yet
                if (!wsOpen || (!st.isHost && st.syncedTrackTitle.isBlank())) {
                    pollLatestSnapshot(code, sinceWindow = "2m")
                }
            }
        }
    }

    private fun encodeTrackJson(tr: MusicTrack): JSONObject {
        val directStream = tr.bestPlayableUrl().takeIf {
            it.startsWith("http", true) && !tr.id.startsWith("yt_") && !it.contains("googlevideo.com", true)
        }.orEmpty()
        return JSONObject().apply {
            put("id", tr.id)
            put("title", tr.title)
            put("artist", tr.artist)
            put("album", tr.album)
            put("dur", tr.durationSec)
            put("img", tr.imageUrl)
            put("yt", tr.youtubeUrl)
            put("url", directStream)
            put("stag", tr.sourceTag)
        }
    }

    private fun encodeQueueWindow(queue: List<MusicTrack>, currentIndex: Int): Pair<JSONArray, Int> {
        if (queue.isEmpty()) return JSONArray() to 0
        val maxItems = 25
        val start = if (queue.size <= maxItems) 0 else (currentIndex - 4).coerceIn(0, queue.size - maxItems)
        val end = (start + maxItems).coerceAtMost(queue.size)
        val arr = JSONArray()
        for (i in start until end) {
            arr.put(encodeTrackJson(queue[i]))
        }
        val relIdx = (currentIndex - start).coerceIn(0, (arr.length() - 1).coerceAtLeast(0))
        return arr to relIdx
    }

    private fun broadcastHostState(force: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost || st.roomCode.length != 4) return
        val pb = MusicPlayerController.state.value
        val tr = pb.currentTrack
        val key = "${tr?.id.orEmpty()}|${pb.isPlaying}|${pb.positionMs / 2000L}|${pb.queue.size}|${pb.currentIndex}|${st.liveAudioAllowed}"
        val now = System.currentTimeMillis()
        if (!force && key == lastBroadcastKey && now - lastBroadcastAtMs < 4_000L) return
        lastBroadcastKey = key
        lastBroadcastAtMs = now
        val nextSeq = maxOf(now, lastSentSeq + 1L)
        lastSentSeq = nextSeq

        val (queueArr, relIdx) = encodeQueueWindow(pb.queue, pb.currentIndex)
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
            put("posMs", pb.positionMs)
            put("sentAtMs", now)
            put("queueIdx", relIdx)
            if (queueArr.length() > 0) {
                put("queue", queueArr)
            }
            if (tr != null) {
                put("track", encodeTrackJson(tr))
            }
        }
        scope.launch {
            val ok = postTopicMessage(st.roomCode, payload.toString())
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

    private fun connectWebSocket(code: String, since: String = "15s") {
        val url = "wss://ntfy.sh/${topicForCode(code)}/ws?since=$since"
        val req = Request.Builder().url(url).build()
        webSocket = NetClient.httpClient.newWebSocket(req, object : WebSocketListener() {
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
                        delay(3500L)
                        if (_roomState.value.active && _roomState.value.roomCode == code) {
                            connectWebSocket(code, since = "15s")
                        }
                    }
                }
            }
        })
    }

    private fun pollLatestSnapshot(code: String, sinceWindow: String = "20m"): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}/json?poll=1&since=$sinceWindow"
            val req = Request.Builder().url(url).build()
            val body = NetClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                resp.body?.string().orEmpty()
            }
            var newestState: JSONObject? = null
            var newestSeq = 0L
            for (line in body.lines()) {
                if (line.isBlank()) continue
                val (stateObj, _) = parseAndApplyNonStateLine(line, silentToast = true)
                if (stateObj != null) {
                    val seq = stateObj.optLong("seq", stateObj.optLong("sentAtMs", 0L))
                    if (seq >= newestSeq) {
                        newestSeq = seq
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
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val ev = PartyReactionEvent(
                id = clientId.ifBlank { evId.ifBlank { "${ts}_$senderId" } },
                sender = senderName,
                text = text,
                tsMs = ts,
                isMine = isMine,
                kind = kind
            )
            val newReactions = (listOf(ev) + cur.reactions).distinctBy { it.id }.take(60)
            val newMembers = cur.membersSeen + senderName
            _roomState.value = cur.copy(reactions = newReactions, membersSeen = newMembers)
            if (cur.isHost && !isMine && (text.contains("joined", true) || text.contains("synced", true))) {
                broadcastHostState(force = true)
            }
            if (!silentToast && !isMine && text.isNotBlank()) {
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
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val reqTrack = decodeTrackJson(trJson)
            if (cur.isHost && !isMine) {
                val reqObj = PartySongRequest(
                    id = evId.ifBlank { "${ts}_$senderId" },
                    sender = senderName,
                    track = reqTrack,
                    tsMs = ts
                )
                val updatedPending = enqueuePendingRequest(cur.pendingRequests, reqObj)
                _roomState.value = cur.copy(
                    pendingRequests = updatedPending,
                    membersSeen = cur.membersSeen + senderName
                )
                if (!silentToast) {
                    mainHandler.post {
                        appContext?.let { ctx ->
                            Toast.makeText(ctx, "🎵 $senderName suggested '${reqTrack.title}'", Toast.LENGTH_LONG).show()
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
        val rawYt = trackJson.optString("yt")
        val normalizedYt = rawYt.ifBlank {
            if (rawId.startsWith("yt_") && rawId.length > 3) {
                "https://www.youtube.com/watch?v=${rawId.removePrefix("yt_")}"
            } else ""
        }
        val streamUrl = trackJson.optString("url")
        return MusicTrack(
            id = rawId.ifBlank { "party_${trackJson.optString("title").hashCode()}" },
            title = trackJson.optString("title"),
            artist = trackJson.optString("artist"),
            album = trackJson.optString("album"),
            durationSec = trackJson.optInt("dur", 0),
            imageUrl = trackJson.optString("img"),
            youtubeUrl = normalizedYt,
            streamUrl320 = streamUrl,
            streamUrl160 = streamUrl,
            streamUrl96 = streamUrl,
            sourceTag = trackJson.optString("stag", "Party")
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
        val seq = payload.optLong("seq", payload.optLong("sentAtMs", 0L))
        if (seq > 0L && seq <= lastAppliedSeq) return
        if (seq > 0L) lastAppliedSeq = seq

        val hostName = payload.optString("hostName", "Host").ifBlank { "Host" }
        val djOpen = payload.optBoolean("djOpen", false)
        val liveAudioAllowed = payload.optBoolean("liveAudioAllowed", payload.optBoolean("voiceEnabled", cur.liveAudioAllowed))
        val isPlaying = payload.optBoolean("isPlaying", false)
        val rawPosMs = payload.optLong("posMs", 0L)
        val sentAt = payload.optLong("sentAtMs", System.currentTimeMillis())
        val latencyShift = if (isPlaying) (System.currentTimeMillis() - sentAt).coerceIn(0L, 120_000L) else 0L
        val targetPosMs = (rawPosMs + latencyShift).coerceAtLeast(0L)

        val queueList = decodeQueueArray(payload.optJSONArray("queue"))
        val queueIdx = payload.optInt("queueIdx", 0).coerceIn(0, (queueList.size - 1).coerceAtLeast(0))

        val trackJson = payload.optJSONObject("track")
        if (trackJson == null || trackJson.optString("title").isBlank()) {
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
            track.copy(youtubeUrl = "https://www.youtube.com/watch?v=${track.id.removePrefix("yt_")}")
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
            val resolveStartedMs = System.currentTimeMillis()
            scope.launch {
                try {
                    val resolved = resolveTrackGuaranteed(track)
                    if (remoteSyncToken.get() != token) return@launch
                    val latestPos = pendingSyncTargetPosMs
                    val latestPlay = pendingSyncShouldPlay
                    val latestQueue = pendingSyncedQueue
                    val latestIdx = pendingSyncedIndex
                    val resolveDelayMs = if (latestPlay) {
                        (System.currentTimeMillis() - resolveStartedMs).coerceIn(0L, 15_000L)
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
                } else if (abs(curPlayback.positionMs - targetPosMs) > 2500L) {
                    MusicPlayerController.seekTo(targetPosMs)
                }
            }
        }
    }

    private fun publishReactionPayload(
        code: String,
        sender: String,
        text: String,
        kind: String = "chat",
        clientId: String = ""
    ) {
        val obj = JSONObject().apply {
            put("type", "reaction")
            put("room", code)
            put("senderId", devicePeerId)
            put("sender", sender)
            put("text", text)
            put("kind", kind)
            if (clientId.isNotBlank()) put("clientId", clientId)
            put("sentAtMs", System.currentTimeMillis())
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
            NetClient.httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
