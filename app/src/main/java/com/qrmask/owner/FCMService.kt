package com.qrmask.owner

import android.content.Intent
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

// الرن حالياً شغال بـ Firestore listener طول ما التطبيق شغال (مفتوح أو في الخلفية حديث).
// الخدمة دي جاهزة للمرحلة الجاية: Cloud Function تبعت FCM لما التطبيق يكون مقفول.
class FCMService : FirebaseMessagingService() {

    override fun onMessageReceived(msg: RemoteMessage) {
        if (msg.data["type"] == "call") {
            val callId = msg.data["callId"] ?: return
            val i = Intent(this, IncomingCallActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            i.putExtra("callId", callId)
            i.putExtra("code", msg.data["code"] ?: "")
            startActivity(i)
        }
    }

    override fun onNewToken(token: String) {
        getSharedPreferences("carqr", MODE_PRIVATE)
            .edit().putString("fcm", token).apply()
    }
}
