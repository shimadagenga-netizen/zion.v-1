package com.zion.p2p.nativeapp

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

data class ChatEntity(
    val pubkey: String,
    val name: String,
    val nick: String,
    val lastText: String,
    val lastTs: Long,
    val unread: Int
)

data class MessageEntity(
    val id: String,
    val eventId: String,
    val chatPubkey: String,
    val fromMe: Boolean,
    val type: String,          // "text", "voice", "circle", "media"
    val body: String,
    val duration: Int = 0,
    val mediaPath: String? = null,
    val mediaKind: String? = null, // "image" | "video"
    val waveform: List<Int> = emptyList(),
    val replySender: String? = null,
    val replyPreview: String? = null,
    val reactions: List<String> = emptyList(),
    val createdAt: Long,
    val status: String = "delivered"
)

class ZionDbHelper(context: Context) : SQLiteOpenHelper(context, "zion_p2p_native.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chats (
                pubkey TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                nick TEXT NOT NULL,
                last_text TEXT NOT NULL DEFAULT '',
                last_ts INTEGER NOT NULL DEFAULT 0,
                unread INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS messages (
                id TEXT PRIMARY KEY,
                event_id TEXT UNIQUE,
                chat_pubkey TEXT NOT NULL,
                from_me INTEGER NOT NULL,
                msg_type TEXT NOT NULL,
                body TEXT NOT NULL,
                duration INTEGER NOT NULL DEFAULT 0,
                media_path TEXT,
                media_kind TEXT,
                waveform TEXT,
                reply_sender TEXT,
                reply_preview TEXT,
                reactions TEXT,
                created_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'delivered'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_chat_ts ON messages(chat_pubkey, created_at)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS deleted_events (
                event_id TEXT PRIMARY KEY
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE messages ADD COLUMN media_path TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE messages ADD COLUMN media_kind TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE messages ADD COLUMN waveform TEXT") } catch (_: Exception) {}
            db.execSQL("CREATE TABLE IF NOT EXISTS deleted_events (event_id TEXT PRIMARY KEY)")
        }
        if (oldVersion < 3) {
            try { db.execSQL("ALTER TABLE messages ADD COLUMN reply_sender TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE messages ADD COLUMN reply_preview TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE messages ADD COLUMN reactions TEXT") } catch (_: Exception) {}
        }
    }

    fun upsertChat(chat: ChatEntity) {
        val cv = ContentValues().apply {
            put("pubkey", chat.pubkey)
            put("name", chat.name)
            put("nick", chat.nick)
            put("last_text", chat.lastText)
            put("last_ts", chat.lastTs)
            put("unread", chat.unread)
        }
        writableDatabase.insertWithOnConflict("chats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateChatMeta(pubkey: String, name: String, nick: String) {
        val existing = getChat(pubkey)
        if (existing == null) {
            upsertChat(ChatEntity(pubkey, name, nick, "", System.currentTimeMillis() / 1000L, 0))
        } else {
            val cv = ContentValues().apply {
                put("name", name)
                put("nick", nick)
            }
            writableDatabase.update("chats", cv, "pubkey = ?", arrayOf(pubkey))
        }
    }

    fun getChat(pubkey: String): ChatEntity? {
        readableDatabase.rawQuery(
            "SELECT pubkey, name, nick, last_text, last_ts, unread FROM chats WHERE pubkey = ?",
            arrayOf(pubkey)
        ).use { c ->
            if (c.moveToFirst()) {
                return ChatEntity(
                    pubkey = c.getString(0),
                    name = c.getString(1),
                    nick = c.getString(2),
                    lastText = c.getString(3),
                    lastTs = c.getLong(4),
                    unread = c.getInt(5)
                )
            }
        }
        return null
    }

    fun listChats(): List<ChatEntity> {
        val out = mutableListOf<ChatEntity>()
        readableDatabase.rawQuery(
            "SELECT pubkey, name, nick, last_text, last_ts, unread FROM chats ORDER BY last_ts DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ChatEntity(
                        pubkey = c.getString(0),
                        name = c.getString(1),
                        nick = c.getString(2),
                        lastText = c.getString(3),
                        lastTs = c.getLong(4),
                        unread = c.getInt(5)
                    )
                )
            }
        }
        return out
    }

    fun clearUnread(pubkey: String) {
        val cv = ContentValues().apply { put("unread", 0) }
        writableDatabase.update("chats", cv, "pubkey = ?", arrayOf(pubkey))
    }

    fun deleteChat(pubkey: String) {
        writableDatabase.delete("messages", "chat_pubkey = ?", arrayOf(pubkey))
        writableDatabase.delete("chats", "pubkey = ?", arrayOf(pubkey))
    }

    fun clearChatMessages(pubkey: String) {
        writableDatabase.delete("messages", "chat_pubkey = ?", arrayOf(pubkey))
        val cv = ContentValues().apply {
            put("last_text", "")
            put("unread", 0)
        }
        writableDatabase.update("chats", cv, "pubkey = ?", arrayOf(pubkey))
    }

    fun markEventDeleted(eventId: String) {
        if (eventId.isBlank()) return
        val cv = ContentValues().apply { put("event_id", eventId) }
        writableDatabase.insertWithOnConflict("deleted_events", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun isEventDeleted(eventId: String): Boolean {
        if (eventId.isBlank()) return false
        readableDatabase.rawQuery("SELECT 1 FROM deleted_events WHERE event_id = ?", arrayOf(eventId)).use { c ->
            return c.moveToFirst()
        }
    }

    fun deleteMessage(eventId: String, chatPubkey: String) {
        markEventDeleted(eventId)
        writableDatabase.delete("messages", "event_id = ? OR id = ?", arrayOf(eventId, eventId))
        refreshChatPreview(chatPubkey)
    }

    fun toggleReaction(eventId: String, emoji: String): Boolean {
        var current = mutableListOf<String>()
        var found = false
        readableDatabase.rawQuery("SELECT reactions FROM messages WHERE event_id = ? OR id = ?", arrayOf(eventId, eventId)).use { c ->
            if (c.moveToFirst()) {
                found = true
                val raw = c.getString(0)
                if (!raw.isNullOrBlank()) {
                    try {
                        val arr = JSONArray(raw)
                        for (i in 0 until arr.length()) current.add(arr.optString(i, ""))
                    } catch (_: Exception) {}
                }
            }
        }
        if (!found) return false
        current = current.filter { it.isNotBlank() }.toMutableList()
        if (current.contains(emoji)) current.remove(emoji) else current.add(emoji)
        val cv = ContentValues().apply {
            put("reactions", if (current.isEmpty()) null else JSONArray(current).toString())
        }
        writableDatabase.update("messages", cv, "event_id = ? OR id = ?", arrayOf(eventId, eventId))
        return true
    }

    private fun refreshChatPreview(chatPubkey: String) {
        val msgs = getMessages(chatPubkey, 1)
        val last = msgs.lastOrNull()
        val cv = ContentValues().apply {
            if (last == null) {
                put("last_text", "")
            } else {
                put("last_text", previewForMessage(last))
                put("last_ts", last.createdAt)
            }
        }
        writableDatabase.update("chats", cv, "pubkey = ?", arrayOf(chatPubkey))
    }

    fun previewForMessage(msg: MessageEntity): String = when (msg.type) {
        "voice" -> "🎤 Голосовое (${msg.duration}с)"
        "circle" -> "🎬 Кружочек (${msg.duration}с)"
        "media" -> if (msg.mediaKind == "video") "🎥 Видео" else "📷 Фото"
        else -> msg.body
    }

    fun insertMessage(msg: MessageEntity, incrementUnread: Boolean): Boolean {
        if (isEventDeleted(msg.eventId)) return false
        val wfJson = if (msg.waveform.isNotEmpty()) JSONArray(msg.waveform).toString() else null
        val rxJson = if (msg.reactions.isNotEmpty()) JSONArray(msg.reactions).toString() else null
        val cv = ContentValues().apply {
            put("id", msg.id)
            put("event_id", msg.eventId)
            put("chat_pubkey", msg.chatPubkey)
            put("from_me", if (msg.fromMe) 1 else 0)
            put("msg_type", msg.type)
            put("body", msg.body)
            put("duration", msg.duration)
            put("media_path", msg.mediaPath)
            put("media_kind", msg.mediaKind)
            put("waveform", wfJson)
            put("reply_sender", msg.replySender)
            put("reply_preview", msg.replyPreview)
            put("reactions", rxJson)
            put("created_at", msg.createdAt)
            put("status", msg.status)
        }
        val row = writableDatabase.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (row == -1L) return false

        val preview = previewForMessage(msg)
        val existing = getChat(msg.chatPubkey)
        if (existing != null) {
            val newUnread = if (incrementUnread && !msg.fromMe) existing.unread + 1 else existing.unread
            val newLastTs = maxOf(existing.lastTs, msg.createdAt)
            val newLastText = if (msg.createdAt >= existing.lastTs) preview else existing.lastText
            upsertChat(existing.copy(lastText = newLastText, lastTs = newLastTs, unread = newUnread))
        }
        return true
    }

    fun getMessages(chatPubkey: String, limit: Int = 250): List<MessageEntity> {
        val out = mutableListOf<MessageEntity>()
        readableDatabase.rawQuery(
            """
            SELECT id, event_id, chat_pubkey, from_me, msg_type, body, duration, media_path, media_kind, waveform, reply_sender, reply_preview, reactions, created_at, status
            FROM (
                SELECT * FROM messages WHERE chat_pubkey = ? ORDER BY created_at DESC LIMIT ?
            ) ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(chatPubkey, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val wf = parseIntArray(c.getString(9))
                val rx = parseStringArray(c.getString(12))
                out.add(
                    MessageEntity(
                        id = c.getString(0),
                        eventId = c.getString(1) ?: c.getString(0),
                        chatPubkey = c.getString(2),
                        fromMe = c.getInt(3) == 1,
                        type = c.getString(4),
                        body = c.getString(5),
                        duration = c.getInt(6),
                        mediaPath = c.getString(7),
                        mediaKind = c.getString(8),
                        waveform = wf,
                        replySender = c.getString(10),
                        replyPreview = c.getString(11),
                        reactions = rx,
                        createdAt = c.getLong(13),
                        status = c.getString(14)
                    )
                )
            }
        }
        return out
    }

    private fun parseIntArray(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Int>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optInt(i, 50))
        } catch (_: Exception) {}
        return out
    }

    private fun parseStringArray(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) out.add(s)
            }
        } catch (_: Exception) {}
        return out
    }
}
