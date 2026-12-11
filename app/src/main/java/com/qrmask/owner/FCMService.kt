package com.qrmask.owner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class FCMService : FirebaseMessagingService() {

    private val channelId = "incoming_calls_v2"

    // كل ما التوكن يتغير أو التطبيق يفتح - يتخزن مرتبط بالحساب في tokens/{uid}
    override fun onNewToken(token: String) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        FirebaseFirestore.getInstance()
            .collection("tokens").document(user.uid)
            .set(mapOf(
                "token" to token,
                "updatedAt" to FieldValue.serverTimestamp()
            ))
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        val data = remoteMessage.data
        if (data["type"] == "call") {
            val callId = data["callId"] ?: return
            val code = data["code"] ?: ""
            notifyIncomingCall(callId, code, data["item"] ?: "")
        }
    }

    private fun notifyIncomingCall(callId: String, code: String, itemKey: String) {
        val i = Intent(this, IncomingCallActivity::class.java)
        i.putExtra("callId", callId)
        i.putExtra("code", code)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        val pi = PendingIntent.getActivity(
            this, callId.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "مكالمات واردة", NotificationManager.IMPORTANCE_HIGH)
            val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ch.setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            ch.enableVibration(true)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            ch.setBypassDnd(true)
            nm.deleteNotificationChannel("incoming_calls")
            nm.createNotificationChannel(ch)
        }

        fun actionIntent(extra: String, req: Int): PendingIntent {
            val ai = Intent(this, IncomingCallActivity::class.java)
            ai.putExtra("callId", callId); ai.putExtra("code", code); ai.putExtra(extra, true)
            ai.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return PendingIntent.getActivity(
                this, callId.hashCode() + req, ai,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val title = "📞 مكالمة واردة"
        val item = ItemTypes.all.firstOrNull { it.key == itemKey }
        val text = if (item != null) "شخص مسح ستيكر ${item.owned} ويطلب التواصل معك" else "شخص مسح الستيكر ويطلب التواصل معك"
        val big = "$text الآن.\nالكود: $code"
        val green = 0xFF22C55E.toInt()

        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, channelId) else Notification.Builder(this)
        b.setContentTitle(title)
            .setContentText(text)
            .setSubText(code)
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setSmallIcon(R.drawable.ic_stat_call)
            .setColor(green)
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "رفض", actionIntent("autoReject", 1)).build())
            .addAction(Notification.Action.Builder(null, "رد", actionIntent("autoAccept", 2)).build())
            .setCategory(Notification.CATEGORY_CALL)
            .setAutoCancel(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b.setFullScreenIntent(pi, true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setTimeoutAfter(45000)
        } else {
            @Suppress("DEPRECATION")
            b.setPriority(Notification.PRIORITY_HIGH)
        }
        val n: Notification = b.build()

        nm.notify(1001, n)

        // لو التطبيق شغال في المقدمة افتح الشاشة مباشرة
        // لو مقفول أندرويد ممكن يمنعها - وساعتها الإشعار الكامل فوق هو اللي هيفتحها
        try {
            startActivity(i)
        } catch (e: Exception) {}
    }
}
