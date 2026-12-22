package com.example.domain

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Local notification helper for incoming chat requests and new messages.
 * Note: For background server-pushed FCM notifications, add Firebase Cloud Messaging
 * in the Firebase Console and wire a FirebaseMessagingService.
 */
object NotificationHelper {
    const val CHANNEL_MESSAGES = "nearchat_messages"
    const val CHANNEL_REQUESTS = "nearchat_requests"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val messagesChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "New messages from nearby rooms and private chats"
        }
        val requestsChannel = NotificationChannel(
            CHANNEL_REQUESTS,
            "Chat Requests",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming 1-to-1 private chat requests"
        }
        manager.createNotificationChannel(messagesChannel)
        manager.createNotificationChannel(requestsChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showMessageAlert(context: Context, notificationId: Int, title: String, body: String) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked dynamically
        }
    }

    fun showChatRequestAlert(context: Context, senderName: String) {
        showMessageAlert(
            context = context,
            notificationId = senderName.hashCode(),
            title = "New NearChat request",
            body = "$senderName wants to start a private chat"
        )
    }
}
