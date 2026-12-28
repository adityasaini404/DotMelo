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
    val tsMs: Long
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
    val memberName: String = "You",
    val hostName: String = "",
    val connected: Boolean = false,
    val syncedTrackTitle: String = "",
    val syncedArtist: String = "",
    val statusText: String = "",
    val reactions: List<PartyReactionEvent> = emptyList(),
    val membersSeen: Set<String> = emptySet(),
    val pendingRequests: List<PartySongRequest> = emptyList()
)

/**
 * Real-time 4-digit code Listening Party engine powered by OkHttp WebSockets + HTTP pub/sub (`ntfy.sh`).
 * Syncs tracks, playback state, seek timestamp, chat/emoji reactions, and Co-DJ guest song requests
 * seamlessly across Android phones and Web / Laptop DotMelo Studio clients.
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
    private var guestPollJob: Job? = null
    private var lastSentSeq: Long = 0L
    private var lastAppliedSeq: Long = 0L
    private var activeRoomEpoch: Long = 0L
    private var lastBroadcastKey: String = ""
    private var lastBroadcastAtMs: Long = 0L
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

    private fun topicForCode(code: String): String = "${TOPIC_PREFIX}${code.trim()}"

    fun generateFourDigitCode(): String = Random.nextInt(1000, 10000).toString()

    fun shareInviteUrl(code: String): String =
        "https://adityasaini404.github.io/DotMelo/player.html?party=${code.trim()}"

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
        seenEventIds.clear()

        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = true,
            djOpen = false,
            memberName = cleanName,
            hostName = cleanName,
            connected = false,
            statusText = "Starting room #$code...",
            membersSeen = setOf(cleanName)
        )

        connectWebSocket(code, since = "5s")
        broadcastHostState(force = true)
        startHostHeartbeat()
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
            val found = pollLatestSnapshot(code)
            connectWebSocket(code, since = "15s")
            publishReactionPayload(code, cleanName, "joined the party 🎧")
            startGuestBackupPoll(code)
            mainHandler.post {
                if (found) {
                    onResult?.invoke(true, "Joined Party #$code! Syncing track...")
                } else {
                    _roomState.value = _roomState.value.copy(
                        statusText = "Connected to #$code • Waiting for host song..."
                    )
                    onResult?.invoke(true, "Joined #$code — waiting for host to play a song")
                }
            }
        }
    }

    fun leaveParty(silent: Boolean = false) {
        val cur = _roomState.value
        if (cur.active && !silent) {
            val msg = if (cur.isHost) "ended the party" else "left the party"
            scope.launch {
                publishReactionPayload(cur.roomCode, cur.memberName, msg)
            }
        }
        remoteSyncToken.incrementAndGet()
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = null
        guestPollJob?.cancel()
        guestPollJob = null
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

    fun sendReaction(emojiOrText: String) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) return
        val clean = emojiOrText.trim().take(80)
        if (clean.isBlank()) return
        scope.launch {
            publishReactionPayload(st.roomCode, st.memberName, clean)
        }
    }

    fun suggestOrPlayTrack(track: MusicTrack) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || st.roomCode.length != 4) return
        if (st.isHost) {
            mainHandler.post { MusicPlayerController.playSingleTrack(ctx, track) }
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
        scope.launch { postTopicMessage(st.roomCode, payload.toString()) }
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

    fun approveRequest(requestId: String) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId }
        )
        scope.launch {
            val resolved = resolveTrackGuaranteed(req.track)
            publishReactionPayload(st.roomCode, st.memberName, "✓ Approved '${resolved.title}' (by ${req.sender})")
            mainHandler.post {
                Toast.makeText(ctx, "Approved & playing '${resolved.title}'", Toast.LENGTH_SHORT).show()
                MusicPlayerController.playSingleTrack(ctx, resolved)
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

    private fun startGuestBackupPoll(code: String) {
        guestPollJob?.cancel()
        guestPollJob = scope.launch {
            while (_roomState.value.active && !_roomState.value.isHost && _roomState.value.roomCode == code) {
                delay(10_000L)
                if (!_roomState.value.connected) {
                    pollLatestSnapshot(code)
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

    private fun broadcastHostState(force: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost || st.roomCode.length != 4) return
        val pb = MusicPlayerController.state.value
        val tr = pb.currentTrack
        val key = "${tr?.id.orEmpty()}|${pb.isPlaying}|${pb.positionMs / 2000L}|${st.djOpen}|${tr?.bestPlayableUrl().orEmpty().take(32)}"
        val now = System.currentTimeMillis()
        if (!force && key == lastBroadcastKey && now - lastBroadcastAtMs < 4_000L) return
        lastBroadcastKey = key
        lastBroadcastAtMs = now
        val nextSeq = maxOf(now, lastSentSeq + 1L)
        lastSentSeq = nextSeq

        val payload = JSONObject().apply {
            put("type", "state")
            put("room", st.roomCode)
            put("epoch", activeRoomEpoch)
            put("senderId", devicePeerId)
            put("hostName", st.hostName.ifBlank { st.memberName })
            put("djOpen", st.djOpen)
            put("seq", nextSeq)
            put("isPlaying", pb.isPlaying)
            put("posMs", pb.positionMs)
            put("sentAtMs", now)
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
                    statusText = if (tr != null) "Live #${st.roomCode} • ${tr.title}" else "Live #${st.roomCode} • Pick a song to play"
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

    private fun pollLatestSnapshot(code: String): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}/json?poll=1&since=20m"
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
        val type = payload.optString("type")
        if (type == "reaction") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val text = payload.optString("text")
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val ev = PartyReactionEvent(evId.ifBlank { "$ts" }, senderName, text, ts)
            val newReactions = (listOf(ev) + cur.reactions).distinctBy { it.id }.take(18)
            val newMembers = cur.membersSeen + senderName
            _roomState.value = cur.copy(reactions = newReactions, membersSeen = newMembers)
            // When any new guest joins, Host immediately pushes exact current track + timestamp!
            if (cur.isHost && senderId != devicePeerId && text.contains("joined", ignoreCase = true)) {
                broadcastHostState(force = true)
            }
            if (!silentToast && senderId != devicePeerId && text.isNotBlank()) {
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
            if (cur.isHost && senderId != devicePeerId) {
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
                            Toast.makeText(
                                ctx,
                                "🎵 $senderName suggested '${reqTrack.title}' — Open Party to Approve",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            return null to true
        }

        if (type == "state") {
            if (cur.isHost || senderId == devicePeerId) return null to true
            return payload to false
        }
        return null to true
    }

    private fun decodeTrackJson(trackJson: JSONObject): MusicTrack {
        val streamUrl = trackJson.optString("url")
        return MusicTrack(
            id = trackJson.optString("id"),
            title = trackJson.optString("title"),
            artist = trackJson.optString("artist"),
            album = trackJson.optString("album"),
            durationSec = trackJson.optInt("dur", 0),
            imageUrl = trackJson.optString("img"),
            youtubeUrl = trackJson.optString("yt"),
            streamUrl320 = streamUrl,
            streamUrl160 = streamUrl,
            streamUrl96 = streamUrl,
            sourceTag = trackJson.optString("stag", "Party")
        )
    }

    private fun applyParsedStatePacket(payload: JSONObject) {
        val cur = _roomState.value
        if (!cur.active || cur.isHost) return
        val seq = payload.optLong("seq", payload.optLong("sentAtMs", 0L))
        if (seq > 0L && seq < lastAppliedSeq) return
        if (seq > 0L) lastAppliedSeq = seq

        val hostName = payload.optString("hostName", "Host")
        val djOpen = payload.optBoolean("djOpen", false)
        val isPlaying = payload.optBoolean("isPlaying", false)
        val rawPosMs = payload.optLong("posMs", 0L)
        val sentAt = payload.optLong("sentAtMs", System.currentTimeMillis())
        val latencyShift = if (isPlaying) (System.currentTimeMillis() - sentAt).coerceIn(0L, 120_000L) else 0L
        val targetPosMs = (rawPosMs + latencyShift).coerceAtLeast(0L)

        val trackJson = payload.optJSONObject("track")
        if (trackJson == null) {
            _roomState.value = cur.copy(
                hostName = hostName,
                djOpen = djOpen,
                connected = true,
                membersSeen = cur.membersSeen + hostName,
                statusText = "Joined #${cur.roomCode} • Host idle"
            )
            return
        }
        val remoteTrack = decodeTrackJson(trackJson)
        _roomState.value = cur.copy(
            hostName = hostName,
            djOpen = djOpen,
            connected = true,
            syncedTrackTitle = remoteTrack.title,
            syncedArtist = remoteTrack.artist,
            membersSeen = cur.membersSeen + hostName,
            statusText = "Listening with $hostName • ${remoteTrack.title}"
        )
        applyRemotePlaybackState(remoteTrack, targetPosMs, isPlaying)
    }

    private suspend fun resolveTrackGuaranteed(track: MusicTrack): MusicTrack {
        if (track.bestPlayableUrl().isNotBlank() && !track.id.startsWith("yt_")) {
            return track
        }
        val direct = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(track) }.getOrNull()
        if (direct != null && direct.bestPlayableUrl().isNotBlank()) return direct

        val saavnMatch = runCatching {
            MusicRepository.searchJioSaavnMatch(track.title, track.artist)
        }.getOrNull()
        if (saavnMatch != null && saavnMatch.bestPlayableUrl().isNotBlank()) {
            return saavnMatch.copy(
                imageUrl = saavnMatch.imageUrl.ifBlank { track.imageUrl },
                youtubeUrl = track.youtubeUrl.ifBlank { saavnMatch.youtubeUrl }
            )
        }

        val ytCand = runCatching {
            YouTubeNewPipeSource.searchSongs("${track.title} ${track.artist.substringBefore(",")}".trim(), 3)
                .firstOrNull()
        }.getOrNull()
        if (ytCand != null) {
            val ytResolved = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(ytCand) }.getOrNull()
            if (ytResolved != null && ytResolved.bestPlayableUrl().isNotBlank()) return ytResolved
        }
        return direct ?: track
    }

    private fun applyRemotePlaybackState(track: MusicTrack, targetPosMs: Long, isPlaying: Boolean) {
        val ctx = appContext ?: return
        val localSt = MusicPlayerController.state.value
        val curLocal = localSt.currentTrack
        val sameTrack = curLocal != null && (
            curLocal.id == track.id ||
                (curLocal.title.equals(track.title, true) &&
                    curLocal.artist.substringBefore(",").trim().equals(track.artist.substringBefore(",").trim(), true))
            )

        if (!sameTrack) {
            val token = remoteSyncToken.incrementAndGet()
            val resolveStartedMs = System.currentTimeMillis()
            scope.launch {
                val resolved = resolveTrackGuaranteed(track)
                if (remoteSyncToken.get() != token) return@launch
                val resolveDelayMs = if (isPlaying) {
                    (System.currentTimeMillis() - resolveStartedMs).coerceIn(0L, 15_000L)
                } else {
                    0L
                }
                val finalPosMs = (targetPosMs + resolveDelayMs).coerceAtLeast(0L)
                mainHandler.post {
                    if (remoteSyncToken.get() == token && _roomState.value.active) {
                        MusicPlayerController.applyPartySyncState(ctx, resolved, finalPosMs, isPlaying)
                    }
                }
            }
        } else {
            mainHandler.post {
                if (localSt.isPlaying != isPlaying) {
                    MusicPlayerController.applyPartySyncPlayPause(ctx, isPlaying, targetPosMs)
                } else if (abs(localSt.positionMs - targetPosMs) > 2500L) {
                    MusicPlayerController.seekTo(targetPosMs)
                }
            }
        }
    }

    private fun publishReactionPayload(code: String, sender: String, text: String) {
        val obj = JSONObject().apply {
            put("type", "reaction")
            put("room", code)
            put("senderId", devicePeerId)
            put("sender", sender)
            put("text", text)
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
