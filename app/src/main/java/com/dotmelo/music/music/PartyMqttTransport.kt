package com.dotmelo.music.music

import com.dotmelo.music.utils.NetClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure Kotlin MQTT 3.1.1 over WebSockets (`wss://.../mqtt`) multi-broker client.
 * Replaces unreliable/blocked HTTP polling with instant dual-broker real-time sync
 * (`broker.hivemq.com` + `broker.emqx.io`), retained state snapshots, automatic reconnects,
 * and zero third-party SDK dependencies.
 */
object PartyMqttTransport {

    private val brokerUrls = listOf(
        "wss://broker.hivemq.com:8884/mqtt",
        "wss://broker.emqx.io:8084/mqtt"
    )

    data class DecodedPacket(
        val type: Int,
        val qos: Int = 0,
        val packetId: Int = 0,
        val topic: String = "",
        val payload: String = ""
    )

    private data class BrokerConn(
        val url: String,
        @Volatile var ws: WebSocket? = null,
        @Volatile var connAcked: Boolean = false,
        @Volatile var pingJob: Job? = null,
        @Volatile var reconnectJob: Job? = null,
        @Volatile var attempt: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pktIdGen = AtomicInteger(1)
    private val rxRemainderByBroker = ConcurrentHashMap<String, ByteArray>()
    private val pendingPubAcks = ConcurrentHashMap<Int, (Boolean) -> Unit>()
    private val epoch = AtomicLong(0L)

    @Volatile
    private var activeRoomCode: String = ""
    @Volatile
    private var peerId: String = ""
    @Volatile
    private var onMessageCb: ((topic: String, payload: String) -> Unit)? = null
    @Volatile
    private var onConnStateCb: ((connectedCount: Int) -> Unit)? = null

    private val connections = ConcurrentHashMap<String, BrokerConn>()

    fun start(
        roomCode: String,
        selfPeerId: String,
        onMessage: (topic: String, payload: String) -> Unit,
        onConnectionChanged: (connectedCount: Int) -> Unit
    ) {
        stop()
        val clean = roomCode.trim()
        if (clean.length != 4) return
        val myEpoch = epoch.incrementAndGet()
        activeRoomCode = clean
        peerId = selfPeerId
        onMessageCb = onMessage
        onConnStateCb = onConnectionChanged
        brokerUrls.forEach { url ->
            val bc = BrokerConn(url)
            connections[url] = bc
            connectOne(bc, clean, myEpoch)
        }
    }

    fun stop() {
        epoch.incrementAndGet()
        activeRoomCode = ""
        onMessageCb = null
        onConnStateCb = null
        connections.values.forEach { bc ->
            bc.pingJob?.cancel()
            bc.reconnectJob?.cancel()
            runCatching { bc.ws?.close(1000, "leave") }
            bc.ws = null
            bc.connAcked = false
        }
        connections.clear()
        rxRemainderByBroker.clear()
        pendingPubAcks.values.forEach { runCatching { it(false) } }
        pendingPubAcks.clear()
    }

    fun connectedBrokerCount(): Int = connections.values.count { it.connAcked }

    fun forceReconnectIfNeeded() {
        val code = activeRoomCode
        if (code.length != 4) return
        val myEpoch = epoch.get()
        connections.values.forEach { bc ->
            if (!bc.connAcked) {
                bc.reconnectJob?.cancel()
                connectOne(bc, code, myEpoch)
            }
        }
    }

    fun publish(
        topic: String,
        payload: String,
        retain: Boolean = false,
        qos1: Boolean = false,
        onAck: ((Boolean) -> Unit)? = null
    ): Boolean {
        val activeConns = connections.values.filter { it.connAcked && it.ws != null }
        if (activeConns.isEmpty()) {
            onAck?.invoke(false)
            return false
        }
        val pid = if (qos1) ((pktIdGen.incrementAndGet() and 0x7FFF).coerceAtLeast(1)) else 0
        if (qos1 && onAck != null) {
            pendingPubAcks[pid] = onAck
            scope.launch {
                delay(4_500L)
                pendingPubAcks.remove(pid)?.invoke(false)
            }
        }
        val packet = buildPublishPacket(
            topic = topic,
            payload = payload,
            retain = retain,
            qos = if (qos1) 1 else 0,
            packetId = pid
        ).toByteString()

        var anySent = false
        for (bc in activeConns) {
            val ok = runCatching { bc.ws?.send(packet) == true }.getOrDefault(false)
            if (ok) anySent = true
        }
        if (!qos1) {
            onAck?.invoke(anySent)
        } else if (!anySent) {
            pendingPubAcks.remove(pid)?.invoke(false)
        }
        return anySent
    }

    private fun connectOne(bc: BrokerConn, roomCode: String, myEpoch: Long) {
        if (epoch.get() != myEpoch || activeRoomCode != roomCode) return
        runCatching { bc.ws?.close(1000, "reconnect") }
        bc.ws = null
        bc.connAcked = false
        rxRemainderByBroker.remove(bc.url)

        val req = Request.Builder()
            .url(bc.url)
            .header("Sec-WebSocket-Protocol", "mqtt")
            .build()

        val clientId = "dm_and_${peerId}_${Integer.toHexString(bc.url.hashCode()).take(4)}"
        bc.ws = NetClient.wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (epoch.get() != myEpoch || activeRoomCode != roomCode) {
                    webSocket.close(1000, "stale")
                    return
                }
                webSocket.send(buildConnectPacket(clientId, keepAliveSec = 25).toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (epoch.get() != myEpoch) return
                val incoming = bytes.toByteArray()
                val prev = rxRemainderByBroker[bc.url]
                val combined = if (prev != null && prev.isNotEmpty()) prev + incoming else incoming
                val (packets, remaining) = decodePackets(combined)
                if (remaining.isNotEmpty()) rxRemainderByBroker[bc.url] = remaining
                else rxRemainderByBroker.remove(bc.url)

                for (pkt in packets) {
                    when (pkt.type) {
                        2 -> { // CONNACK
                            bc.connAcked = true
                            bc.attempt = 0
                            val pid = (pktIdGen.incrementAndGet() and 0x7FFF).coerceAtLeast(1)
                            webSocket.send(buildSubscribePacket(pid, "dotmelo/party/v2/$roomCode/#", qos = 1).toByteString())
                            startKeepAlive(bc, webSocket, myEpoch)
                        }
                        9 -> { // SUBACK — subscription active, announce presence/history safely
                            if (bc.connAcked) onConnStateCb?.invoke(connectedBrokerCount())
                        }
                        3 -> { // PUBLISH
                            if (pkt.qos == 1 && pkt.packetId > 0) {
                                webSocket.send(buildPubAckPacket(pkt.packetId).toByteString())
                            }
                            if (pkt.topic.isNotBlank() && pkt.payload.isNotBlank()) {
                                onMessageCb?.invoke(pkt.topic, pkt.payload)
                            }
                        }
                        4 -> { // PUBACK
                            if (pkt.packetId > 0) {
                                pendingPubAcks.remove(pkt.packetId)?.invoke(true)
                            }
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect(bc, roomCode, myEpoch)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleDisconnect(bc, roomCode, myEpoch)
            }
        })
    }

    private fun startKeepAlive(bc: BrokerConn, ws: WebSocket, myEpoch: Long) {
        bc.pingJob?.cancel()
        bc.pingJob = scope.launch {
            while (epoch.get() == myEpoch && bc.connAcked && bc.ws === ws) {
                delay(22_000L)
                if (epoch.get() != myEpoch || !bc.connAcked || bc.ws !== ws) break
                val sent = runCatching { ws.send(byteArrayOf(0xC0.toByte(), 0x00).toByteString()) }.getOrDefault(false)
                if (!sent) break
            }
        }
    }

    private fun handleDisconnect(bc: BrokerConn, roomCode: String, myEpoch: Long) {
        bc.pingJob?.cancel()
        bc.connAcked = false
        bc.ws = null
        if (epoch.get() != myEpoch || activeRoomCode != roomCode) return
        onConnStateCb?.invoke(connectedBrokerCount())
        bc.reconnectJob?.cancel()
        val delayMs = (1_500L shl bc.attempt.coerceAtMost(3)).coerceAtMost(12_000L)
        bc.attempt++
        bc.reconnectJob = scope.launch {
            delay(delayMs)
            if (epoch.get() == myEpoch && activeRoomCode == roomCode) {
                connectOne(bc, roomCode, myEpoch)
            }
        }
    }

    // ====================== PURE MQTT 3.1.1 BINARY WIRE CODEC ======================

    fun encodeRemainingLength(lenInput: Int): ByteArray {
        val out = ByteArrayOutputStream(4)
        var x = lenInput.coerceAtLeast(0)
        do {
            var encodedByte = x % 128
            x /= 128
            if (x > 0) encodedByte = encodedByte or 0x80
            out.write(encodedByte)
        } while (x > 0)
        return out.toByteArray()
    }

    private fun writeUtf8String(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        out.write((b.size shr 8) and 0xFF)
        out.write(b.size and 0xFF)
        out.write(b)
    }

    fun buildConnectPacket(clientId: String, keepAliveSec: Int = 25): ByteArray {
        val body = ByteArrayOutputStream()
        writeUtf8String(body, "MQTT")
        body.write(4) // MQTT 3.1.1
        body.write(0x02) // Clean Session
        body.write((keepAliveSec shr 8) and 0xFF)
        body.write(keepAliveSec and 0xFF)
        writeUtf8String(body, clientId.take(48))
        val bodyBytes = body.toByteArray()
        val rem = encodeRemainingLength(bodyBytes.size)
        return byteArrayOf(0x10) + rem + bodyBytes
    }

    fun buildSubscribePacket(packetId: Int, topicFilter: String, qos: Int = 1): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId shr 8) and 0xFF)
        body.write(packetId and 0xFF)
        writeUtf8String(body, topicFilter)
        body.write(qos and 0x03)
        val bodyBytes = body.toByteArray()
        return byteArrayOf(0x82.toByte()) + encodeRemainingLength(bodyBytes.size) + bodyBytes
    }

    fun buildPublishPacket(
        topic: String,
        payload: String,
        retain: Boolean = false,
        qos: Int = 0,
        packetId: Int = 0
    ): ByteArray {
        val body = ByteArrayOutputStream()
        writeUtf8String(body, topic)
        if (qos > 0) {
            body.write((packetId shr 8) and 0xFF)
            body.write(packetId and 0xFF)
        }
        body.write(payload.toByteArray(Charsets.UTF_8))
        val bodyBytes = body.toByteArray()
        val flags = ((qos and 0x03) shl 1) or (if (retain) 0x01 else 0x00)
        val headerByte = (0x30 or flags).toByte()
        return byteArrayOf(headerByte) + encodeRemainingLength(bodyBytes.size) + bodyBytes
    }

    fun buildPubAckPacket(packetId: Int): ByteArray = byteArrayOf(
        0x40, 0x02,
        ((packetId shr 8) and 0xFF).toByte(),
        (packetId and 0xFF).toByte()
    )

    fun decodePackets(bytes: ByteArray): Pair<List<DecodedPacket>, ByteArray> {
        val packets = mutableListOf<DecodedPacket>()
        var idx = 0
        while (idx + 2 <= bytes.size) {
            val firstByte = bytes[idx].toInt() and 0xFF
            val type = firstByte shr 4
            val qos = (firstByte shr 1) and 0x03
            var multiplier = 1
            var remLen = 0
            var pos = idx + 1
            var encodedByte: Int
            var incompleteHeader = false
            do {
                if (pos >= bytes.size) {
                    incompleteHeader = true
                    break
                }
                encodedByte = bytes[pos++].toInt() and 0xFF
                remLen += (encodedByte and 0x7F) * multiplier
                multiplier *= 128
                if (multiplier > 128 * 128 * 128 * 128) break
            } while ((encodedByte and 0x80) != 0)
            if (incompleteHeader || pos + remLen > bytes.size) break

            when (type) {
                3 -> { // PUBLISH
                    if (remLen >= 2) {
                        val tLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                        val topicStart = pos + 2
                        val topicEnd = (topicStart + tLen).coerceAtMost(pos + remLen)
                        val topic = String(bytes, topicStart, (topicEnd - topicStart).coerceAtLeast(0), Charsets.UTF_8)
                        var payloadStart = topicEnd
                        var pid = 0
                        if (qos > 0 && payloadStart + 2 <= pos + remLen) {
                            pid = ((bytes[payloadStart].toInt() and 0xFF) shl 8) or (bytes[payloadStart + 1].toInt() and 0xFF)
                            payloadStart += 2
                        }
                        val msgLen = ((pos + remLen) - payloadStart).coerceAtLeast(0)
                        val msg = String(bytes, payloadStart, msgLen, Charsets.UTF_8)
                        packets.add(DecodedPacket(type = 3, qos = qos, packetId = pid, topic = topic, payload = msg))
                    }
                }
                4 -> { // PUBACK
                    val pid = if (remLen >= 2) {
                        ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                    } else 0
                    packets.add(DecodedPacket(type = 4, packetId = pid))
                }
                else -> packets.add(DecodedPacket(type = type))
            }
            idx = pos + remLen
        }
        val rem = if (idx < bytes.size) bytes.copyOfRange(idx, bytes.size) else ByteArray(0)
        return packets to rem
    }
}
