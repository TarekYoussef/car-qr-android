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
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    private lateinit var tvCountdown: TextView
    private lateinit var btnAcceptV: View
    private lateinit var btnRejectV: View
    private var player: MediaPlayer? = null
    private var tvHeadline: TextView? = null
    private var avatarView: TextView? = null
    private var statusReg: com.google.firebase.firestore.ListenerRegistration? = null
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

        Ui.setup(this, 0xFF070B14.toInt())

        val root = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF12304A.toInt(), 0xFF0A0F1C.toInt(), 0xFF070B14.toInt())
            )
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(72), dp(24), dp(48))
        }

        col.addView(Ui.text(this, "مكالمة واردة", 15f, Ui.GREEN, true).apply {
            letterSpacing = 0.1f; gravity = Gravity.CENTER
        })

        // أيقونة نابضة
        val avatarBox = FrameLayout(this)
        val pulse1 = View(this).apply { background = Ui.circle(0x3322C55E) }
        val pulse2 = View(this).apply { background = Ui.circle(0x2222C55E) }
        val avatar = TextView(this).also { avatarView = it }.apply {
            text = "📞"; textSize = 46f; gravity = Gravity.CENTER
            background = Ui.circle(0xFF15304A.toInt())
        }
        avatarBox.addView(pulse2, FrameLayout.LayoutParams(dp(200), dp(200), Gravity.CENTER))
        avatarBox.addView(pulse1, FrameLayout.LayoutParams(dp(160), dp(160), Gravity.CENTER))
        avatarBox.addView(avatar, FrameLayout.LayoutParams(dp(120), dp(120), Gravity.CENTER))
        col.addView(avatarBox, Ui.lp(this, 36).apply { height = dp(210) })
        for ((v, delay) in listOf(pulse1 to 0L, pulse2 to 500L)) {
            ObjectAnimator.ofPropertyValuesHolder(
                v,
                PropertyValuesHolder.ofFloat("scaleX", 0.85f, 1.12f),
                PropertyValuesHolder.ofFloat("scaleY", 0.85f, 1.12f),
                PropertyValuesHolder.ofFloat("alpha", 1f, 0.25f)
            ).apply {
                duration = 1300; startDelay = delay
                repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE
                start()
            }
        }

        col.addView(Ui.text(this, "مكالمة واردة", 24f, Ui.INK, true).also { tvHeadline = it }.apply { gravity = Gravity.CENTER },
            Ui.lp(this, 28))
        col.addView(Ui.text(this, code, 15f, Ui.MUTED).apply {
            gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_LTR; letterSpacing = 0.08f
        }, Ui.lp(this, 8))
        tvCountdown = Ui.text(this, "", 13.5f, Ui.MUTED).apply { gravity = Gravity.CENTER }
        col.addView(tvCountdown, Ui.lp(this, 10))

        // مساحة مرنة
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // أزرار دائرية: رفض / رد
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            weightSum = 2f
        }
        fun round(emoji: String, label: String, color: Int, onClick: (View) -> Unit): LinearLayout {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val b = TextView(this).apply {
                text = emoji; textSize = 30f; gravity = Gravity.CENTER
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF), Ui.circle(color), null)
                setOnClickListener(onClick)
            }
            box.addView(b, LinearLayout.LayoutParams(dp(76), dp(76)))
            box.addView(Ui.text(this, label, 14f, Ui.INK, true).apply { gravity = Gravity.CENTER }, Ui.lp(this, 10))
            return box
        }
        btnRejectV = round("✕", "رفض", Ui.RED) { reject() }
        btnAcceptV = round("📞", "رد", Ui.GREEN_DK) { accept(it) }
        row.addView(btnRejectV, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btnAcceptV, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row, Ui.lp(this, 0))

        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // عد تنازلي ظاهر للمستخدم
        val start = System.currentTimeMillis()
        val tick = object : Runnable {
            override fun run() {
                val left = 45 - ((System.currentTimeMillis() - start) / 1000).toInt()
                if (left > 0) { tvCountdown.text = "تنتهي خلال $left ث"; handler.postDelayed(this, 500) }
            }
        }
        handler.post(tick)

        startRing()
        // نوع الشيء (سيارة/حقيبة/...) من بيانات الكود
        db.collection("codes").document(code).get().addOnSuccessListener { c ->
            val t = ItemTypes.all.firstOrNull { it.key == c.getString("type") } ?: return@addOnSuccessListener
            avatarView?.text = t.emoji
            tvHeadline?.text = "حد بيحاول يوصلك بخصوص ${t.owned}"
        }
        // لو المتصل قفل قبل ما أرد -> اقفل الشاشة وأوقف الرنة
        statusReg = db.collection("calls").document(callId).addSnapshotListener { snap, _ ->
            val st = snap?.getString("status") ?: return@addSnapshotListener
            if (!answered && st == "ended") {
                answered = true
                stopRing(); handler.removeCallbacksAndMessages(null)
                Toast.makeText(this, "المتصل أنهى الطلب", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        // مهلة: لو ما ردش خلال 45 ثانية - رفض تلقائي
        handler.postDelayed({ if (!answered) reject() }, 45000)

        // أزرار الإشعار (رد / رفض)
        if (intent.getBooleanExtra("autoReject", false)) reject()
        else if (intent.getBooleanExtra("autoAccept", false)) accept(btnAcceptV)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("autoReject", false)) reject()
        else if (intent.getBooleanExtra("autoAccept", false)) accept(btnAcceptV)
    }

    private fun accept(btn: View) {
        if (answered) return
        answered = true
        stopRing(); handler.removeCallbacksAndMessages(null)
        btn.isEnabled = false; btn.alpha = 0.5f
        db.collection("calls").document(callId)
            .update("status", "accepted", "answeredAt", FieldValue.serverTimestamp())
            .addOnSuccessListener {
                val i = Intent(this, CallActivity::class.java)
                i.putExtra("callId", callId)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                startActivity(i)
                finish()
            }
            .addOnFailureListener { e ->
                answered = false
                btn.isEnabled = true; btn.alpha = 1f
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
        statusReg?.remove()
        MainActivity.shownCallId = null
        stopRing()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
