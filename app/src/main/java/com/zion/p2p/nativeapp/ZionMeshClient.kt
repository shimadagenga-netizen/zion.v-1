package com.zion.p2p.nativeapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DirectoryEntry(val pubkey: String, val nick: String, val tag: String)

private data class ChunkBuffer(
    val total: Int,
    val createdAt: Long,
    val chunks: ConcurrentHashMap<Int, String> = ConcurrentHashMap()
)

class ZionMeshClient(
    private val context: Context,
    private val db: ZionDbHelper,
    private val listener: MeshListener
) {
    interface MeshListener {
        fun onRelayCountChanged(connected: Int, total: Int)
        fun onChatsUpdated()
        fun onMessageAdded(chatPubkey: String, msg: MessageEntity)
        fun onMessageDeleted(chatPubkey: String, eventId: String)
        fun onMessageUpdated(chatPubkey: String)
        fun onDirectoryUpdated(count: Int)
    }

    private val relays = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.primal.net",
        "wss://relay.snort.social"
    )

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val seenEvents = ConcurrentHashMap.newKeySet<String>()
    private val chunkBuffers = ConcurrentHashMap<String, ChunkBuffer>()
    val directory = ConcurrentHashMap<String, DirectoryEntry>()

    private var myPrivHex: String = ""
    private var myPubHex: String = ""
    private var myNick: String = "@neo"
    @Volatile var activeChatPubkey: String? = null
    @Volatile var isAppForeground: Boolean = true
    @Volatile private var started = false
    private var sessionStartSec = 0L

    fun start(privHex: String, pubHex: String, nick: String) {
        stop()
        myPrivHex = privHex
        myPubHex = pubHex
        myNick = nick
        sessionStartSec = System.currentTimeMillis() / 1000L
        started = true
        for (url in relays) connectRelay(url)
    }

    fun stop() {
        started = false
        for (ws in sockets.values) {
            try { ws.close(1000, "stop") } catch (_: Exception) {}
        }
        sockets.clear()
        notifyRelayCount()
    }

    fun connectedCount(): Int = sockets.size

    fun resync() {
        if (!started || myPubHex.isBlank()) return
        for (ws in sockets.values) {
            try { subscribeAndAnnounce(ws) } catch (_: Exception) {}
        }
    }

    private fun connectRelay(url: String) {
        if (!started) return
        val req = Request.Builder().url(url).build()
        client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sockets[url] = webSocket
                notifyRelayCount()
                subscribeAndAnnounce(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleFrame(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(url)
                notifyRelayCount()
                scheduleReconnect(url)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                sockets.remove(url)
                notifyRelayCount()
                scheduleReconnect(url)
            }
        })
    }

    private fun scheduleReconnect(url: String) {
        if (!started) return
        mainHandler.postDelayed({ if (started) connectRelay(url) }, 4500L)
    }

    private fun notifyRelayCount() {
        val c = sockets.size
        mainHandler.post { listener.onRelayCountChanged(c, relays.size) }
    }

    private fun subscribeAndAnnounce(ws: WebSocket) {
        if (myPubHex.isBlank()) return
        val since = (System.currentTimeMillis() / 1000L) - 86400L * 365L
        val subInbox = JSONArray().apply {
            put("REQ"); put("zion-in")
            put(JSONObject().apply {
                put("kinds", JSONArray().put(4))
                put("#p", JSONArray().put(myPubHex))
                put("since", since)
                put("limit", 600)
            })
        }
        val subOutbox = JSONArray().apply {
            put("REQ"); put("zion-out")
            put(JSONObject().apply {
                put("kinds", JSONArray().put(4))
                put("authors", JSONArray().put(myPubHex))
                put("since", since)
                put("limit", 600)
            })
        }
        val subDir = JSONArray().apply {
            put("REQ"); put("zion-dir")
            put(JSONObject().apply {
                put("kinds", JSONArray().put(30078))
                put("#t", JSONArray().put("zion-p2p-dir"))
                put("limit", 250)
            })
        }
        ws.send(subInbox.toString())
        ws.send(subOutbox.toString())
        ws.send(subDir.toString())

        val profileContent = JSONObject().apply {
            put("nick", myNick)
            put("tag", myPubHex.take(4).uppercase())
            put("ts", System.currentTimeMillis())
        }.toString()
        val profileEv = ZionCrypto.buildSignedEvent(
            kind = 30078,
            tags = listOf(listOf("d", "zion-p2p-profile"), listOf("t", "zion-p2p-dir")),
            content = profileContent,
            privHex = myPrivHex,
            pubHex = myPubHex
        )
        ws.send(JSONArray().put("EVENT").put(profileEv).toString())
    }

    private fun handleFrame(raw: String) {
        try {
            val arr = JSONArray(raw)
            if (arr.length() < 3 || arr.getString(0) != "EVENT") return
            val ev = arr.getJSONObject(2)
            val evId = ev.optString("id", "")
            if (evId.isBlank() || !seenEvents.add(evId)) return

            val kind = ev.optInt("kind", -1)
            val authorPub = ev.optString("pubkey", "")

            if (kind == 30078) {
                val obj = JSONObject(ev.optString("content", "{}"))
                val nick = obj.optString("nick", "")
                if (authorPub.length == 64 && nick.isNotBlank()) {
                    val tag = obj.optString("tag", authorPub.take(4).uppercase())
                    directory[authorPub] = DirectoryEntry(authorPub, nick, tag)
                    if (authorPub != myPubHex && db.getChat(authorPub) != null) {
                        db.updateChatMeta(authorPub, nick.removePrefix("@"), "$nick#$tag")
                        mainHandler.post { listener.onChatsUpdated() }
                    }
                    mainHandler.post { listener.onDirectoryUpdated(directory.size) }
                }
                return
            }

            if (kind != 4) return
            val tags = ev.optJSONArray("tags") ?: return
            var targetPub = ""
            for (i in 0 until tags.length()) {
                val t = tags.optJSONArray(i)
                if (t != null && t.length() >= 2 && t.optString(0) == "p") {
                    targetPub = t.optString(1)
                    break
                }
            }
            if (targetPub.length != 64) return
            val isOutgoing = authorPub == myPubHex
            val peerPub = if (isOutgoing) targetPub else authorPub
            if (peerPub == myPubHex) return

            val content = ev.optString("content", "")
            if (!content.startsWith("ZION1:")) return
            val payload = ZionCrypto.decryptFromPeer(myPrivHex, peerPub, content) ?: return
            val pType = payload.optString("type", "")
            val createdAt = ev.optLong("created_at", System.currentTimeMillis() / 1000L)

            if (pType == "delete" || pType == "delete_msg") {
                val tid = payload.optString("targetEventId", payload.optString("eventId", ""))
                if (tid.isNotBlank()) {
                    db.deleteMessage(tid, peerPub)
                    mainHandler.post {
                        listener.onMessageDeleted(peerPub, tid)
                        listener.onChatsUpdated()
                    }
                }
                return
            }

            if (pType == "reaction") {
                val tid = payload.optString("targetEventId", "")
                val emoji = payload.optString("emoji", "")
                if (tid.isNotBlank() && emoji.isNotBlank()) {
                    if (db.toggleReaction(tid, emoji)) {
                        mainHandler.post { listener.onMessageUpdated(peerPub) }
                    }
                }
                return
            }

            if (pType == "clear_chat") {
                db.clearChatMessages(peerPub)
                mainHandler.post { listener.onChatsUpdated() }
                return
            }

            // Multi-chunk transfers: voice_chunk, circle_chunk, media_chunk
            if (pType == "voice_chunk" || pType == "circle_chunk" || pType == "media_chunk") {
                val tid = payload.optString("transferId", "")
                if (tid.isBlank() || db.isEventDeleted(tid)) return
                val total = payload.optInt("total", 1).coerceAtLeast(1)
                val idx = payload.optInt("idx", 0)
                val data = payload.optString("data", "")

                val buf = chunkBuffers.computeIfAbsent(tid) { ChunkBuffer(total, createdAt) }
                buf.chunks[idx] = data
                if (buf.chunks.size < buf.total) return
                chunkBuffers.remove(tid)

                val sb = StringBuilder()
                for (i in 0 until buf.total) sb.append(buf.chunks[i] ?: "")
                val fullDataUrl = sb.toString()

                ensureChatExists(peerPub, payload.optString("nick", ""))

                val prefix = when (pType) {
                    "voice_chunk" -> "vox"
                    "circle_chunk" -> "cir"
                    else -> "med"
                }
                val saved = ZionMediaStore.saveDataUrlToFile(context, fullDataUrl, prefix)
                val msgType = when (pType) {
                    "voice_chunk" -> "voice"
                    "circle_chunk" -> "circle"
                    else -> "media"
                }
                val duration = payload.optInt("duration", if (msgType == "voice") 3 else 4)
                val mediaKind = payload.optString("mediaKind", if (saved?.second?.startsWith("video") == true) "video" else "image")
                val wf = parseWaveform(payload.optJSONArray("waveform"))
                val bodyFallback = when (msgType) {
                    "voice" -> "Голосовое (${duration}с)"
                    "circle" -> "Кружочек (${duration}с)"
                    else -> if (mediaKind == "video") "Видео" else "Фото"
                }

                val msg = MessageEntity(
                    id = "m-${tid.take(16)}",
                    eventId = tid,
                    chatPubkey = peerPub,
                    fromMe = isOutgoing,
                    type = msgType,
                    body = bodyFallback,
                    duration = duration,
                    mediaPath = saved?.first,
                    mediaKind = if (msgType == "media") mediaKind else null,
                    waveform = wf,
                    createdAt = buf.createdAt,
                    status = "delivered"
                )
                persistAndNotify(peerPub, msg, isOutgoing)
                return
            }

            if (pType != "text" && pType != "voice" && pType != "circle" && pType != "media") return
            if (db.isEventDeleted(evId)) return

            ensureChatExists(peerPub, payload.optString("nick", ""))

            var mediaPath: String? = null
            val audioDataUrl = payload.optString("audioDataUrl", "")
            val videoDataUrl = payload.optString("videoDataUrl", "")
            if (pType == "voice" && audioDataUrl.startsWith("data:")) {
                mediaPath = ZionMediaStore.saveDataUrlToFile(context, audioDataUrl, "vox")?.first
            } else if (pType == "circle" && videoDataUrl.startsWith("data:")) {
                mediaPath = ZionMediaStore.saveDataUrlToFile(context, videoDataUrl, "cir")?.first
            }

            val duration = payload.optInt("duration", 0)
            val bodyText = when (pType) {
                "voice" -> "Голосовое (${duration}с)"
                "circle" -> "Кружочек (${duration}с)"
                else -> payload.optString("text", "")
            }

            val msg = MessageEntity(
                id = "m-${evId.take(14)}",
                eventId = evId,
                chatPubkey = peerPub,
                fromMe = isOutgoing,
                type = pType,
                body = bodyText,
                duration = duration,
                mediaPath = mediaPath,
                mediaKind = payload.optString("mediaKind", "").ifBlank { null },
                waveform = parseWaveform(payload.optJSONArray("waveform")),
                replySender = payload.optString("replySender", "").ifBlank { null },
                replyPreview = payload.optString("replyPreview", "").ifBlank { null },
                createdAt = createdAt,
                status = "delivered"
            )
            persistAndNotify(peerPub, msg, isOutgoing)
        } catch (_: Exception) {}
    }

    private fun parseWaveform(arr: JSONArray?): List<Int> {
        if (arr == null || arr.length() == 0) return listOf(35, 65, 50, 85, 60, 78, 45, 70, 58, 42, 68, 52)
        val out = mutableListOf<Int>()
        for (i in 0 until arr.length()) out.add(arr.optInt(i, 50).coerceIn(12, 100))
        return out
    }

    private fun ensureChatExists(peerPub: String, payloadNick: String) {
        if (db.getChat(peerPub) != null) return
        val dir = directory[peerPub]
        val nick = dir?.nick ?: payloadNick.ifBlank { "@${peerPub.take(6)}" }
        val tag = dir?.tag ?: peerPub.take(4).uppercase()
        db.upsertChat(
            ChatEntity(
                pubkey = peerPub,
                name = nick.removePrefix("@"),
                nick = "$nick#$tag",
                lastText = "",
                lastTs = System.currentTimeMillis() / 1000L,
                unread = 0
            )
        )
    }

    private fun persistAndNotify(peerPub: String, msg: MessageEntity, isOutgoing: Boolean) {
        val incUnread = !isOutgoing && (!isAppForeground || activeChatPubkey != peerPub)
        if (db.insertMessage(msg, incUnread)) {
            if (!isOutgoing) {
                ZionMediaStore.playSfx(context, "receive")
                val isRecent = msg.createdAt >= (sessionStartSec - 120L)
                if (isRecent && (!isAppForeground || activeChatPubkey != peerPub)) {
                    val senderName = db.getChat(peerPub)?.name ?: "@${peerPub.take(6)}"
                    val preview = db.previewForMessage(msg)
                    ZionNotifier.showIncomingMessage(context, peerPub, senderName, preview)
                }
            }
            mainHandler.post {
                listener.onMessageAdded(peerPub, msg)
                listener.onChatsUpdated()
            }
        }
    }

    fun sendText(peerPub: String, text: String, replySender: String? = null, replyPreview: String? = null): MessageEntity? {
        if (myPrivHex.isBlank() || peerPub.length != 64 || text.isBlank()) return null
        val payload = JSONObject().apply {
            put("type", "text")
            put("text", text)
            put("nick", myNick)
            if (!replySender.isNullOrBlank()) put("replySender", replySender)
            if (!replyPreview.isNullOrBlank()) put("replyPreview", replyPreview)
            put("ts", System.currentTimeMillis())
        }
        val enc = ZionCrypto.encryptForPeer(myPrivHex, peerPub, payload)
        val ev = ZionCrypto.buildSignedEvent(
            kind = 4,
            tags = listOf(listOf("p", peerPub), listOf("t", "zion-p2p")),
            content = enc,
            privHex = myPrivHex,
            pubHex = myPubHex
        )
        val evId = ev.getString("id")
        seenEvents.add(evId)
        publishEvent(ev)

        val nowSec = System.currentTimeMillis() / 1000L
        val msg = MessageEntity(
            id = "m-${evId.take(14)}",
            eventId = evId,
            chatPubkey = peerPub,
            fromMe = true,
            type = "text",
            body = text,
            replySender = replySender,
            replyPreview = replyPreview,
            createdAt = nowSec,
            status = if (sockets.isNotEmpty()) "delivered" else "queued"
        )
        db.insertMessage(msg, false)
        ZionMediaStore.playSfx(context, "send")
        mainHandler.post {
            listener.onMessageAdded(peerPub, msg)
            listener.onChatsUpdated()
        }
        return msg
    }

    fun sendReaction(peerPub: String, targetEventId: String, emoji: String) {
        if (myPrivHex.isBlank() || peerPub.length != 64 || targetEventId.isBlank()) return
        if (db.toggleReaction(targetEventId, emoji)) {
            mainHandler.post { listener.onMessageUpdated(peerPub) }
        }
        Thread {
            try {
                val payload = JSONObject().apply {
                    put("type", "reaction")
                    put("targetEventId", targetEventId)
                    put("emoji", emoji)
                    put("nick", myNick)
                    put("ts", System.currentTimeMillis())
                }
                val enc = ZionCrypto.encryptForPeer(myPrivHex, peerPub, payload)
                val ev = ZionCrypto.buildSignedEvent(
                    kind = 4,
                    tags = listOf(listOf("p", peerPub), listOf("t", "zion-p2p")),
                    content = enc,
                    privHex = myPrivHex,
                    pubHex = myPubHex
                )
                seenEvents.add(ev.getString("id"))
                publishEvent(ev)
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    fun sendVoice(peerPub: String, filePath: String, durationSec: Int, waveform: List<Int>): MessageEntity? {
        if (myPrivHex.isBlank() || peerPub.length != 64) return null
        val dataUrl = ZionMediaStore.fileToDataUrl(filePath, "audio/mp4") ?: return null
        val transferId = "vox-${System.currentTimeMillis().toString(36)}-${(1000..9999).random()}"
        val nowSec = System.currentTimeMillis() / 1000L
        val msg = MessageEntity(
            id = "m-${transferId.take(16)}",
            eventId = transferId,
            chatPubkey = peerPub,
            fromMe = true,
            type = "voice",
            body = "Голосовое (${durationSec}с)",
            duration = durationSec,
            mediaPath = filePath,
            waveform = waveform,
            createdAt = nowSec,
            status = if (sockets.isNotEmpty()) "delivered" else "queued"
        )
        db.insertMessage(msg, false)
        ZionMediaStore.playSfx(context, "send")
        mainHandler.post {
            listener.onMessageAdded(peerPub, msg)
            listener.onChatsUpdated()
        }

        publishChunksAsync(peerPub, "voice_chunk", transferId, dataUrl, 120) { payload ->
            payload.put("duration", durationSec)
            payload.put("waveform", JSONArray(waveform))
        }
        return msg
    }

    fun sendCircle(peerPub: String, filePath: String, durationSec: Int): MessageEntity? {
        if (myPrivHex.isBlank() || peerPub.length != 64) return null
        val dataUrl = ZionMediaStore.fileToDataUrl(filePath, "video/mp4") ?: return null
        val transferId = "cir-${System.currentTimeMillis().toString(36)}-${(1000..9999).random()}"
        val nowSec = System.currentTimeMillis() / 1000L
        val msg = MessageEntity(
            id = "m-${transferId.take(16)}",
            eventId = transferId,
            chatPubkey = peerPub,
            fromMe = true,
            type = "circle",
            body = "Кружочек (${durationSec}с)",
            duration = durationSec,
            mediaPath = filePath,
            createdAt = nowSec,
            status = if (sockets.isNotEmpty()) "delivered" else "queued"
        )
        db.insertMessage(msg, false)
        ZionMediaStore.playSfx(context, "send")
        mainHandler.post {
            listener.onMessageAdded(peerPub, msg)
            listener.onChatsUpdated()
        }

        publishChunksAsync(peerPub, "circle_chunk", transferId, dataUrl, 60) { payload ->
            payload.put("duration", durationSec)
        }
        return msg
    }

    fun sendMedia(peerPub: String, filePath: String, mediaKind: String, mime: String): MessageEntity? {
        if (myPrivHex.isBlank() || peerPub.length != 64) return null
        val dataUrl = ZionMediaStore.fileToDataUrl(filePath, mime) ?: return null
        val transferId = "med-${System.currentTimeMillis().toString(36)}-${(1000..9999).random()}"
        val nowSec = System.currentTimeMillis() / 1000L
        val msg = MessageEntity(
            id = "m-${transferId.take(16)}",
            eventId = transferId,
            chatPubkey = peerPub,
            fromMe = true,
            type = "media",
            body = if (mediaKind == "video") "Видео" else "Фото",
            mediaPath = filePath,
            mediaKind = mediaKind,
            createdAt = nowSec,
            status = if (sockets.isNotEmpty()) "delivered" else "queued"
        )
        db.insertMessage(msg, false)
        ZionMediaStore.playSfx(context, "send")
        mainHandler.post {
            listener.onMessageAdded(peerPub, msg)
            listener.onChatsUpdated()
        }

        publishChunksAsync(peerPub, "media_chunk", transferId, dataUrl, 120) { payload ->
            payload.put("mediaKind", mediaKind)
        }
        return msg
    }

    fun sendDeleteForEveryone(peerPub: String, targetEventId: String) {
        if (myPrivHex.isBlank() || peerPub.length != 64 || targetEventId.isBlank()) return
        db.deleteMessage(targetEventId, peerPub)
        mainHandler.post {
            listener.onMessageDeleted(peerPub, targetEventId)
            listener.onChatsUpdated()
        }
        Thread {
            try {
                val payload = JSONObject().apply {
                    put("type", "delete")
                    put("targetEventId", targetEventId)
                    put("nick", myNick)
                    put("ts", System.currentTimeMillis())
                }
                val enc = ZionCrypto.encryptForPeer(myPrivHex, peerPub, payload)
                val ev = ZionCrypto.buildSignedEvent(
                    kind = 4,
                    tags = listOf(listOf("p", peerPub), listOf("t", "zion-p2p")),
                    content = enc,
                    privHex = myPrivHex,
                    pubHex = myPubHex
                )
                seenEvents.add(ev.getString("id"))
                publishEvent(ev)

                if (targetEventId.length == 64) {
                    val nip09 = ZionCrypto.buildSignedEvent(
                        kind = 5,
                        tags = listOf(listOf("e", targetEventId)),
                        content = "deleted",
                        privHex = myPrivHex,
                        pubHex = myPubHex
                    )
                    publishEvent(nip09)
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    private fun publishChunksAsync(
        peerPub: String,
        chunkType: String,
        transferId: String,
        fullDataUrl: String,
        maxChunks: Int,
        decorate: (JSONObject) -> Unit
    ) {
        Thread {
            try {
                val chunkSize = 32000
                val total = minOf(maxChunks, (fullDataUrl.length + chunkSize - 1) / chunkSize)
                for (idx in 0 until total) {
                    val start = idx * chunkSize
                    val end = minOf(fullDataUrl.length, start + chunkSize)
                    val slice = fullDataUrl.substring(start, end)
                    val payload = JSONObject().apply {
                        put("type", chunkType)
                        put("transferId", transferId)
                        put("idx", idx)
                        put("total", total)
                        put("data", slice)
                        put("nick", myNick)
                        put("ts", System.currentTimeMillis())
                        decorate(this)
                    }
                    val enc = ZionCrypto.encryptForPeer(myPrivHex, peerPub, payload)
                    val ev = ZionCrypto.buildSignedEvent(
                        kind = 4,
                        tags = listOf(listOf("p", peerPub), listOf("t", "zion-p2p")),
                        content = enc,
                        privHex = myPrivHex,
                        pubHex = myPubHex
                    )
                    seenEvents.add(ev.getString("id"))
                    publishEvent(ev)
                    Thread.sleep(45L)
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    private fun publishEvent(ev: JSONObject) {
        val frame = JSONArray().put("EVENT").put(ev).toString()
        for (ws in sockets.values) {
            try { ws.send(frame) } catch (_: Exception) {}
        }
    }
}
