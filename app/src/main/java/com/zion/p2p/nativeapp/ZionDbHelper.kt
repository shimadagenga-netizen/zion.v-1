package com.zion.p2p.nativeapp

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class ChatItem(
    val pubkey: String,
    val name: String,
    val nick: String,
    val lastText: String,
    val lastTime: Long,
    val unread: Int
)

data class MsgItem(
    val eventId: String,
    val peerPubkey: String,
    val isMe: Boolean,
    val type: String,
    val text: String,
    val createdAt: Long
)

class ZionDbHelper(context: Context) : SQLiteOpenHelper(context, "zion_native_p2p.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE chats (
                pubkey TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                nick TEXT NOT NULL,
                last_text TEXT NOT NULL DEFAULT '',
                last_time INTEGER NOT NULL DEFAULT 0,
                unread INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                event_id TEXT PRIMARY KEY,
                peer_pubkey TEXT NOT NULL,
                is_me INTEGER NOT NULL,
                type TEXT NOT NULL,
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_msg_peer_time ON messages(peer_pubkey, created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun upsertChat(pubkey: String, name: String, nick: String) {
        val db = writableDatabase
        val cur = db.rawQuery("SELECT pubkey FROM chats WHERE pubkey = ?", arrayOf(pubkey))
        val exists = cur.moveToFirst()
        cur.close()
        if (!exists) {
            val cv = ContentValues().apply {
                put("pubkey", pubkey)
                put("name", name)
                put("nick", nick)
                put("last_text", "")
                put("last_time", System.currentTimeMillis() / 1000L)
                put("unread", 0)
            }
            db.insert("chats", null, cv)
        } else {
            val cv = ContentValues().apply {
                put("name", name)
                put("nick", nick)
            }
            db.update("chats", cv, "pubkey = ?", arrayOf(pubkey))
        }
    }

    fun insertMessage(msg: MsgItem, incrementUnread: Boolean): Boolean {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("event_id", msg.eventId)
            put("peer_pubkey", msg.peerPubkey)
            put("is_me", if (msg.isMe) 1 else 0)
            put("type", msg.type)
            put("text", msg.text)
            put("created_at", msg.createdAt)
        }
        val rowId = db.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (rowId == -1L) return false

        val preview = when (msg.type) {
            "voice" -> "🎤 Голосовое (в web/v2)"
            "circle" -> "🟢 Кружочек (в web/v2)"
            "media" -> "📎 Медиа (в web/v2)"
            else -> msg.text
        }
        val unreadSql = if (incrementUnread) "unread = unread + 1," else ""
        db.execSQL(
            "UPDATE chats SET $unreadSql last_text = ?, last_time = MAX(last_time, ?) WHERE pubkey = ?",
            arrayOf(preview, msg.createdAt, msg.peerPubkey)
        )
        return true
    }

    fun clearUnread(pubkey: String) {
        writableDatabase.execSQL("UPDATE chats SET unread = 0 WHERE pubkey = ?", arrayOf(pubkey))
    }

    fun deleteChat(pubkey: String) {
        writableDatabase.delete("messages", "peer_pubkey = ?", arrayOf(pubkey))
        writableDatabase.delete("chats", "pubkey = ?", arrayOf(pubkey))
    }

    fun getAllChats(): List<ChatItem> {
        val list = mutableListOf<ChatItem>()
        val cur = readableDatabase.rawQuery(
            "SELECT pubkey, name, nick, last_text, last_time, unread FROM chats ORDER BY last_time DESC",
            null
        )
        while (cur.moveToNext()) {
            list.add(
                ChatItem(
                    pubkey = cur.getString(0),
                    name = cur.getString(1),
                    nick = cur.getString(2),
                    lastText = cur.getString(3),
                    lastTime = cur.getLong(4),
                    unread = cur.getInt(5)
                )
            )
        }
        cur.close()
        return list
    }

    fun getMessages(peerPubkey: String): List<MsgItem> {
        val list = mutableListOf<MsgItem>()
        val cur = readableDatabase.rawQuery(
            "SELECT event_id, peer_pubkey, is_me, type, text, created_at FROM messages WHERE peer_pubkey = ? ORDER BY created_at ASC",
            arrayOf(peerPubkey)
        )
        while (cur.moveToNext()) {
            list.add(
                MsgItem(
                    eventId = cur.getString(0),
                    peerPubkey = cur.getString(1),
                    isMe = cur.getInt(2) == 1,
                    type = cur.getString(3),
                    text = cur.getString(4),
                    createdAt = cur.getLong(5)
                )
            )
        }
        cur.close()
        return list
    }
}
