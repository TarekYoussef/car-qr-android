package com.qrmask.owner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class FCMService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // نحفظ محلياً + نرفعه لـ Firestore لو المستخدم مسجل دخول
        getSharedPreferences("carqr", MODE_PRIVATE)
            .edit().putString("fcm_token", token).apply()
        try {
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            if (uid != null) {
                FirebaseFirestore.getInstance().collection("tokens").document(uid)
                    .set(mapOf(
                        "token" to token,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
            }
        } catch (_: Exception) {}
    }

override fun onMessageReceived(remoteMessage: RemoteMessage) {
    android.widget.Toast.makeText(this, "وصل إشعار FCM", android.widget.Toast.LENGTH_LONG).show()
    val data = remoteMessage.data
    if (data["type"] == "call") {
        val callId = data["callId"] ?: return
        val code = data["code"] ?: ""
        notifyIncomingCall(callId, code)
    }
}

    private fun notifyIncomingCall(callId: String, code: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        // 1) جرّب فتح شاشة الرن مباشرة (بينجح لو النظام سمح)
        try {
            startActivity(
                Intent(this, IncomingCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("callId", callId)
                    .putExtra("code", code)
            )
            return
        } catch (_: Exception) {
            // النظام منع الفتح من الخلفية → نكمل بالإشعار بشاشة كاملة
        }

        // 2) إشعار Full-Screen: يفتح شاشة الرن أوتوماتيك حتى والشاشة مقفولة
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "مكالمات السيارة", NotificationManager.IMPORTANCE_HIGH
            )
            ch.enableVibration(true)
            ch.setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                null
            )
            nm.createNotificationChannel(ch)
        }

        val pi = PendingIntent.getActivity(
            this, callId.hashCode(),
            Intent(this, IncomingCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("callId", callId)
                .putExtra("code", code),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            // أيقونة نظام جاهزة — المشروع مافيهوش مجلد mipmap
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("مكالمة واردة")
            .setContentText("شخص بيحاول يوصل لك — كود السيارة $code")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        try {
            nm.notify(callId.hashCode(), notif)
        } catch (_: Exception) {}
    }

    companion object {
        private const val CHANNEL_ID = "incoming_calls"
    }
}
