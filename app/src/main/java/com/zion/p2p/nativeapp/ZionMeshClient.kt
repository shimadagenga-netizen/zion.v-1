package com.zion.p2p.nativeapp

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DirectoryPeer(
    val pubkey: String,
    val nick: String,
    val tag: String
)

class ZionMeshClient(
    private val onStatusChanged: (connected: Int, total: Int) -> Unit,
    private val onDirectoryUpdated: () -> Unit,
    private val onMessageReceived: (peerPubkey: String, peerNick: String, msg: MsgItem) -> Unit
) {
    val relays = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.primal.net",
        "wss://relay.snort.social"
    )

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val seenEvents = ConcurrentHashMap.newKeySet<String>()
    val directory = ConcurrentHashMap<String, DirectoryPeer>()

    @Volatile private var identity: ZionIdentity? = null
    @Volatile private var myNick: String = "@zion"

    fun start(id: ZionIdentity, nick: String) {
        identity = id
        myNick = nick
        stop()
        relays.forEach { connectRelay(it) }
    }

    fun stop() {
        sockets.values.forEach { runCatching { it.close(1000, "restart") } }
        sockets.clear()
        onStatusChanged(0, relays.size)
    }

    fun connectedCount(): Int = sockets.size

    private fun connectRelay(url: String) {
        val req = Request.Builder().url(url).build()
        client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                sockets[url] = ws
                onStatusChanged(sockets.size, relays.size)
                subscribeAndAnnounce(ws)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleRelayFrame(text)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                sockets.remove(url)
                onStatusChanged(sockets.size, relays.size)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                sockets.remove(url)
                onStatusChanged(sockets.size, relays.size)
            }
        })
    }

    private fun subscribeAndAnnounce(ws: WebSocket) {
        val id = identity ?: return
        // Subscribe to ZION directory profiles (kind 30078)
        val dirReq = JSONArray().put("REQ").put("zion-dir").put(
            JSONObject().put("kinds", JSONArray().put(30078)).put("#t", JSONArray().put("zion-p2p-v1")).put("limit", 120)
        )
        ws.send(dirReq.toString())

        // Subscribe to incoming and outgoing encrypted DMs (kind 4)
        val inReq = JSONArray().put("REQ").put("zion-dm-in").put(
            JSONObject().put("kinds", JSONArray().put(4)).put("#p", JSONArray().put(id.pubHex)).put("limit", 150)
        )
        ws.send(inReq.toString())

        val outReq = JSONArray().put("REQ").put("zion-dm-out").put(
            JSONObject().put("kinds", JSONArray().put(4)).put("authors", JSONArray().put(id.pubHex)).put("limit", 150)
        )
        ws.send(outReq.toString())

        // Publish our own profile
        val profile = JSONObject()
            .put("nick", myNick)
            .put("tag", id.tag)
            .put("bio", "ZION // P2P Native")
            .put("v", 1)
        val ev = ZionCrypto.buildSignedEvent(
            30078,
            listOf(listOf("d", "zion-p2p-profile-v1"), listOf("t", "zion-p2p-v1")),
            profile.toString(),
            id.privHex,
            id.pubHex
        )
        ws.send(JSONArray().put("EVENT").put(ev).toString())
    }

    fun sendTextMessage(peerPubkey: String, text: String): MsgItem? {
        val id = identity ?: return null
        val payload = JSONObject()
            .put("type", "text")
            .put("text", text)
            .put("nick", myNick)
            .put("ts", System.currentTimeMillis())
        val encrypted = ZionCrypto.encryptForPeer(id.privHex, peerPubkey, payload)
        val ev = ZionCrypto.buildSignedEvent(
            4,
            listOf(listOf("p", peerPubkey), listOf("t", "zion-p2p")),
            encrypted,
            id.privHex,
            id.pubHex
        )
        val evId = ev.getString("id")
        seenEvents.add(evId)
        val frame = JSONArray().put("EVENT").put(ev).toString()
        sockets.values.forEach { runCatching { it.send(frame) } }
        return MsgItem(
            eventId = evId,
            peerPubkey = peerPubkey,
            isMe = true,
            type = "text",
            text = text,
            createdAt = ev.getLong("created_at")
        )
    }

    private fun handleRelayFrame(raw: String) {
        val id = identity ?: return
        try {
            val arr = JSONArray(raw)
            if (arr.length() < 3 || arr.getString(0) != "EVENT") return
            val ev = arr.getJSONObject(2)
            val evId = ev.optString("id", "")
            if (evId.isEmpty() || !seenEvents.add(evId)) return

            val kind = ev.optInt("kind", -1)
            val evPub = ev.optString("pubkey", "")
            val content = ev.optString("content", "")
            val createdAt = ev.optLong("created_at", System.currentTimeMillis() / 1000L)

            if (kind == 30078 && evPub.length == 64) {
                val p = runCatching { JSONObject(content) }.getOrNull() ?: return
                val nick = p.optString("nick", "")
                if (nick.isNotEmpty()) {
                    val tag = p.optString("tag", evPub.take(4).uppercase())
                    directory[evPub] = DirectoryPeer(evPub, nick, tag)
                    onDirectoryUpdated()
                }
                return
            }

            if (kind == 4 && content.startsWith("ZION1:")) {
                val tags = ev.optJSONArray("tags")
                var targetPub = ""
                if (tags != null) {
                    for (i in 0 until tags.length()) {
                        val t = tags.optJSONArray(i)
                        if (t != null && t.length() >= 2 && t.optString(0) == "p") {
                            targetPub = t.optString(1)
                            break
                        }
                    }
                }
                val isMe = (evPub == id.pubHex)
                val peerPub = if (isMe) targetPub else evPub
                if (peerPub.length != 64 || peerPub == id.pubHex) return

                val payload = ZionCrypto.decryptFromPeer(id.privHex, peerPub, content) ?: return
                val type = payload.optString("type", "text")
                if (type == "circle_chunk" || type == "media_chunk" || type == "voice_chunk" || type == "delete_msg") {
                    return
                }
                val text = when (type) {
                    "text" -> payload.optString("text", "")
                    "voice" -> "🎤 Голосовое (${payload.optInt("duration", 0)}с)"
                    "circle" -> "🟢 Кружочек (${payload.optInt("duration", 0)}с)"
                    else -> payload.optString("text", "📎 Медиа")
                }
                val peerNick = directory[peerPub]?.nick ?: payload.optString("nick", "@${peerPub.take(6)}")
                val msg = MsgItem(evId, peerPub, isMe, type, text, createdAt)
                onMessageReceived(peerPub, peerNick, msg)
            }
        } catch (_: Exception) {
        }
    }
}
