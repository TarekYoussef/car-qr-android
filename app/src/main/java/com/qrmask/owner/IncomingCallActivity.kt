package com.qrmask.owner

import android.app.Activity
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore

class IncomingCallActivity : Activity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var callId: String
    private var answered = false
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // اعرض شاشة الرن فوق الشاشة المقفولة ولّي صوتها (لما الإشعار الكامل يفتحها والتليفون مقفول)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager)
                .requestDismissKeyguard(this, null)
        }
        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        // نشيل أي إشعار رن ظاهر (من FCM أو خدمة الرن) عشان الرنة ما تشتغلش مرتين
        try {
            val nmx = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            nmx.cancel(1001); nmx.cancel(2001)
        } catch (_: Exception) {}

        val user = auth.currentUser
        if (user == null || !user.isEmailVerified) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish(); return
        }
        callId = intent.getStringExtra("callId") ?: ""
        val code = intent.getStringExtra("code") ?: ""
        if (callId.isEmpty()) { finish(); return }

        title = "مكالمة واردة"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(56), dp(24), dp(24))
        }

        box.addView(TextView(this).apply {
            text = "في حد مسح ستيكر عربيتك دلوقتي"
            textSize = 20f
            setPadding(0, dp(8), 0, dp(16))
        })
        box.addView(TextView(this).apply {
            text = "الكود: $code"
            textSize = 26f
            setPadding(0, 0, 0, dp(8))
        })
        box.addView(TextView(this).apply {
            text = "المتصل مستني ردك - لو ما رديتش خلال 45 ثانية هيتقفل المكالمة تلقائياً."
            textSize = 14f
            setPadding(0, 0, 0, dp(24))
        })

        val btnAccept = Button(this).apply { text = "قبول المكالمة" }
        btnAccept.setOnClickListener { accept(btnAccept) }
        box.addView(btnAccept)

        val btnReject = Button(this).apply { text = "رفض المكالمة" }
        btnReject.setOnClickListener { reject() }
        box.addView(btnReject)

        setContentView(box)

        startRing()
        // مهلة: لو ما ردش خلال 45 ثانية - رفض تلقائي
        handler.postDelayed({ if (!answered) reject() }, 45000)
    }

    private fun accept(btn: Button) {
        if (answered) return
        answered = true
        stopRing(); handler.removeCallbacksAndMessages(null)
        btn.isEnabled = false
        db.collection("calls").document(callId)
            .update("status", "accepted", "answeredAt", FieldValue.serverTimestamp())
            .addOnSuccessListener {
                val i = Intent(this, CallActivity::class.java)
                i.putExtra("callId", callId)
                startActivity(i)
                finish()
            }
            .addOnFailureListener { e ->
                answered = false
                btn.isEnabled = true
                Toast.makeText(this, "تعذر قبول المكالمة: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    // الرفض بيكتب الإشارة في Firestore - وصفحة الويب هتقفل برسالة "رفض مالك السيارة المكالمة"
    private fun reject() {
        if (answered) return
        answered = true
        stopRing(); handler.removeCallbacksAndMessages(null)
        db.collection("calls").document(callId)
            .update("status", "rejected", "updatedAt", FieldValue.serverTimestamp())
        MainActivity.shownCallId = null
        Toast.makeText(this, "تم رفض المكالمة", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun startRing() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            player = MediaPlayer().apply {
                setDataSource(this@IncomingCallActivity, uri)
                isLooping = true
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                prepare()
                start()
            }
        } catch (e: Exception) { }
    }

    private fun stopRing() {
        try { player?.stop(); player?.release() } catch (e: Exception) {}
        player = null
    }

    override fun onDestroy() {
        MainActivity.shownCallId = null
        stopRing()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
