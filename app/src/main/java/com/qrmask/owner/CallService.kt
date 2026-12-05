package com.qrmask.owner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class CallService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "incoming_call") return

        val carId = message.data["carId"] ?: return
        val channel = message.data["channel"] ?: return
        val appId = message.data["appId"] ?: return
        val token = message.data["token"] ?: return
        val uid = message.data["uid"] ?: "2"
        val expiresIn = message.data["expiresIn"]?.toIntOrNull() ?: 120

        val intent = Intent(this, IncomingCallActivity::class.java).apply {
            putExtra("carId", carId)
            putExtra("channel", channel)
            putExtra("appId", appId)
            putExtra("token", token)
            putExtra("uid", uid)
            putExtra("expiresIn", expiresIn)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val pending = PendingIntent.getActivity(
            this, carId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("calls", "المكالمات", NotificationManager.IMPORTANCE_HIGH)
            )
        }

        val notif = NotificationCompat.Builder(this, "calls")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("مكالمة بخصوص سيارتك")
            .setContentText("مارّ يحاول الوصول إليك — سيارة: $carId")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pending, true)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        nm.notify(carId.hashCode(), notif)
    }
}
