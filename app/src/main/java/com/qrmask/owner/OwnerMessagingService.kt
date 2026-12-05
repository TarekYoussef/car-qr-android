package com.qrmask.owner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class OwnerMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        val carId = getSharedPreferences("qrmask", MODE_PRIVATE)
            .getString("carId", null) ?: return
        FirebaseFirestore.getInstance()
            .collection("cars")
            .document(carId)
            .update("ownerToken", token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val carId = message.data["carId"] ?: return
        val appId = message.data["appId"]
        val channel = message.data["channel"]
        val token = message.data["token"]
        val uid = message.data["uid"] ?: "2"

        val intent = Intent(this, IncomingCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra("carId", carId)
            putExtra("appId", appId)
            putExtra("channel", channel)
            putExtra("token", token)
            putExtra("uid", uid)
        }

        // محاولة فتح الشاشة مباشرة (تنجح عندما يكون التطبيق مفتوحاً)
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }

        // إشعار ملء الشاشة (يعمل عندما يكون التطبيق بالخلفية أو الهاتف مقفلاً)
        showCallNotification(intent)
    }

    private fun showCallNotification(intent: Intent) {
        val pi = PendingIntent.getActivity(
            this, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                "calls", "المكالمات الواردة", NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(ch)
        }

        val notif = NotificationCompat.Builder(this, "calls")
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("مكالمة حول سيارتك")
            .setContentText("شخص يحاول التواصل معك — اضغط لفتح شاشة المكالمة")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()

        try {
            nm.notify(2001, notif)
        } catch (_: Exception) {
        }
    }
}
