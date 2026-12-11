package com.qrmask.owner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * خدمة المكالمة الجارية فقط (مش دايمة): بتشتغل من لحظة الرد لحد إنهاء المكالمة.
 * بتخلّي المايك والصوت شغالين لما تفتح تطبيق تاني، وبتعرض إشعار "مكالمة جارية"
 * بنقرة واحدة ترجعك لشاشة المكالمة + زر إنهاء.
 */
class CallForegroundService : Service() {

    companion object {
        const val EXTRA_CALL_ID = "callId"
        private const val CHANNEL = "ongoing_call"
        private const val NOTIF_ID = 3001
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val callId = intent?.getStringExtra(EXTRA_CALL_ID) ?: ""
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "مكالمة جارية", NotificationManager.IMPORTANCE_LOW)
            ch.setSound(null, null)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }

        fun pending(req: Int, hangup: Boolean): PendingIntent {
            val i = Intent(this, CallActivity::class.java)
                .putExtra("callId", callId)
                .putExtra("hangup", hangup)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(
                this, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
                else Notification.Builder(this)
        b.setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("مكالمة جارية")
            .setContentText("اضغط للرجوع لشاشة المكالمة")
            .setColor(0xFF22C55E.toInt())
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(pending(1, false))
            .addAction(Notification.Action.Builder(null, "إنهاء", pending(2, true)).build())
        val n = b.build()

        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(true)
        super.onDestroy()
    }
}
