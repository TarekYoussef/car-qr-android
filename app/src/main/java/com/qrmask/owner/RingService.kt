package com.qrmask.owner

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

// خدمة الرن الدائمة: مستمع Firestore شغال طول الوقت (خدمة أمامية بإشعار صغير ثابت)
// دي اللي بتخلي المكالمة توصل حتى والتطبيق مقفول تماماً - بدون الاعتماد على FCM
// لأن أجهزة كتير (Infinix/Tecno/Xiaomi/Samsung) بتمنع رسائل FCM من إيقاظ التطبيق المقفول
class RingService : Service() {

    private var callsReg: ListenerRegistration? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fsiChannelId = "incoming_calls_service"
    private val ongoingChannelId = "ring_service_status"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // خدمة أمامية لازم تبدأ فوراً (خلال 5 ثوان من startForegroundService)
        // ونغلفها بـ try عشان لو أندرويد 12+ منع تشغيل الخدمة من الخلفية ما يقعش التطبيق
        val ongoing = buildOngoingNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(2002, ongoing, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(2002, ongoing)
            }
        } catch (e: Exception) {
            stopSelf(); return
        }
        listenCalls()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // START_STICKY: لو النظام قتل العملية بيرجع يشغّل الخدمة تلقائياً
        return START_STICKY
    }

    // أهم إضافة في النسخة 2.5: لما المستخدم يسحب التطبيق من النوافذ الأخيرة،
    // أغلب الهواتف الحديثة بتقتل العملية كلها حتى لو الخدمة أمامية.
    // بنجدول إعادة تشغيل الخدمة بعد ثانية واحدة - المنبه ده بيشتغل حتى وضع السكون
    // لأن التطبيق مستثنى من قيود البطارية (زر حماية الرن في التطبيق)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val restart = Intent(applicationContext, RingService::class.java)
        val pi = PendingIntent.getService(applicationContext, 1, restart,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
        val am = getSystemService(ALARM_SERVICE) as AlarmManager
        try {
            am.setExactAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                System.currentTimeMillis() + 1000, pi)
        } catch (_: Exception) {}
        super.onTaskRemoved(rootIntent)
    }

    // نفس مستمع MainActivity لكن شغال طول الوقت من الخدمة حتى والتطبيق مقفول
    // مع شفاء ذاتي: لو الاتصال بفايل (شبكة ضعيفة/قتل عمليات فرعية) بيرجع يسجل نفسه بعد 10 ثواني
    private fun listenCalls() {
        if (callsReg != null) return
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) { stopSelf(); return }
        callsReg = FirebaseFirestore.getInstance().collection("calls")
            .whereEqualTo("ownerUid", user.uid)
            .whereEqualTo("status", "ringing")
            .addSnapshotListener { snap, e ->
                if (e != null || snap == null) {
                    callsReg?.remove(); callsReg = null
                    mainHandler.postDelayed({ listenCalls() }, 10000)
                    return@addSnapshotListener
                }
                val doc = snap.documents.firstOrNull() ?: return@addSnapshotListener
                if (MainActivity.shownCallId == doc.id) return@addSnapshotListener
                MainActivity.shownCallId = doc.id
                showIncoming(doc.id, doc.getString("code") ?: "")
            }
    }

    // عرض شاشة الرن: نحاول فتح النشاط مباشرة، وبنطلق إشعار ملء الشاشة كطبقة أمان
    // (الإشعار بتاع ملء الشاشة هو اللي بيفتح الشاشة فوق القفل لو أندرويد منع الفتح المباشر)
    private fun showIncoming(callId: String, code: String) {
        val i = Intent(this, IncomingCallActivity::class.java)
        i.putExtra("callId", callId)
        i.putExtra("code", code)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try { startActivity(i) } catch (_: Exception) {}
        postFullScreenNotification(callId, code)
    }

    private fun postFullScreenNotification(callId: String, code: String) {
        val i = Intent(this, IncomingCallActivity::class.java)
        i.putExtra("callId", callId)
        i.putExtra("code", code)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(this, callId.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(fsiChannelId, "مكالمات واردة (خدمة الرن)", NotificationManager.IMPORTANCE_HIGH)
            val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ch.setSound(sound, AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            ch.enableVibration(true)
            nm.createNotificationChannel(ch)
        }

        val n: Notification
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            n = Notification.Builder(this, fsiChannelId)
                .setContentTitle("في حد مسح ستيكر عربيتك")
                .setContentText("الكود: $code - دوس لعرض المكالمة")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setCategory(Notification.CATEGORY_CALL)
                .setAutoCancel(true)
                .build()
        } else {
            n = Notification.Builder(this)
                .setContentTitle("في حد مسح ستيكر عربيتك")
                .setContentText("الكود: $code - دوس لعرض المكالمة")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .setPriority(Notification.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
        }
        try { nm.notify(2001, n) } catch (_: Exception) {}
    }

    // الإشعار الصغير الثابت بتاع الخدمة - من غير صوت، مجرد إشارة إن الحماية شغالة
    private fun buildOngoingNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(ongoingChannelId, "حالة خدمة الرن", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, ongoingChannelId)
        else
            Notification.Builder(this)
        return b.setContentTitle("QR Mask شغال")
            .setContentText("مستعد لاستقبال مكالمات الستيكر حتى والتطبيق مقفول")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        callsReg?.remove()
        super.onDestroy()
    }
}
