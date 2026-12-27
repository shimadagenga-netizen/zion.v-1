package com.zion.p2p.nativeapp

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object ZionNotifier {
    const val CHANNEL_MESSAGES = "zion_p2p_messages"
    const val CHANNEL_SYNC = "zion_p2p_sync"
    const val EXTRA_OPEN_PEER_PUB = "open_peer_pub"
    private const val SYNC_NOTIF_ID = 1001

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val msgCh = NotificationChannel(
                CHANNEL_MESSAGES,
                "Сообщения ZION // P2P",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Входящие зашифрованные сообщения, голосовые и кружочки"
                enableVibration(true)
            }
            val syncCh = NotificationChannel(
                CHANNEL_SYNC,
                "Фоновая связь ZION Mesh",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Поддерживает P2P-соединение для доставки уведомлений"
                setShowBadge(false)
            }
            nm.createNotificationChannel(msgCh)
            nm.createNotificationChannel(syncCh)
        }
    }

    fun hasPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    fun showIncomingMessage(ctx: Context, peerPub: String, senderName: String, preview: String) {
        if (!hasPermission(ctx)) return
        ensureChannels(ctx)
        try {
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_PEER_PUB, peerPub)
            }
            val notifId = (peerPub.hashCode() and 0x7FFFFFFF).coerceAtLeast(2000)
            val pi = PendingIntent.getActivity(
                ctx,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(ctx, CHANNEL_MESSAGES)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(senderName)
                .setContentText(preview)
                .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            NotificationManagerCompat.from(ctx).notify(notifId, notif)
        } catch (_: Exception) {}
    }

    fun cancelForPeer(ctx: Context, peerPub: String) {
        try {
            val notifId = (peerPub.hashCode() and 0x7FFFFFFF).coerceAtLeast(2000)
            NotificationManagerCompat.from(ctx).cancel(notifId)
        } catch (_: Exception) {}
    }

    fun buildSyncNotification(ctx: Context): android.app.Notification {
        ensureChannels(ctx)
        val openIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            ctx,
            SYNC_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("ZION // P2P активен")
            .setContentText("Шифрованный P2P-канал на связи")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    fun startKeepAlive(ctx: Context) {
        try {
            val intent = Intent(ctx, ZionKeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        } catch (_: Exception) {}
    }

    fun stopKeepAlive(ctx: Context) {
        try {
            ctx.stopService(Intent(ctx, ZionKeepAliveService::class.java))
        } catch (_: Exception) {}
    }
}

class ZionKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notif = ZionNotifier.buildSyncNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(1001, notif)
            }
        } catch (_: Exception) {
            stopSelf()
        }
        return START_STICKY
    }
}
