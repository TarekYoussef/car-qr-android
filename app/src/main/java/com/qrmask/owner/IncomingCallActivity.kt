package com.qrmask.owner

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import io.agora.rtc2.Constants
import io.agora.rtc2.DataStreamConfig
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import java.util.Locale

class IncomingCallActivity : Activity() {

    private var appId: String? = null
    private var channel: String? = null
    private var token: String? = null
    private var uid = 2
    private var carId = ""

    private var engine: RtcEngine? = null
    private var countdown: CountDownTimer? = null
    private var pendingJoin = false
    private var ended = false
    private var streamId = -1
    private var muted = false
    private var speakerOn = true
    private var msgListener: ListenerRegistration? = null

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    private lateinit var statePill: TextView
    private lateinit var msgBanner: TextView
    private lateinit var incomingControls: LinearLayout
    private lateinit var activeControls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var timerText: TextView
    private lateinit var msgButton: Button
    private lateinit var muteButton: Button
    private lateinit var speakerButton: Button

    private val handler = object : IRtcEngineEventHandler() {

        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            runOnUiThread {
                statusText.text = "متصل — تحدث الآن"
                statusText.setTextColor(0xFF22C55E.toInt())
                timerText.visibility = View.VISIBLE
                sendSignal("accept")
                createStream()
                startCountdown()
            }
        }

        override fun onUserJoined(uid: Int, elapsed: Int) {
            runOnUiThread {
                if (!ended) {
                    statusText.text = "متصل — تحدث الآن"
                    statusText.setTextColor(0xFF22C55E.toInt())
                }
            }
        }

        override fun onUserOffline(uid: Int, reason: Int) {
            runOnUiThread { endCall("انتهت المكالمة") }
        }

        override fun onError(err: Int) {
            runOnUiThread {
                if (err == 109 || err == 110) {
                    endCall("انتهت صلاحية وقت المكالمة")
                } else {
                    endCall("حدث خطأ في الاتصال ($err)")
                }
            }
        }

        override fun onStreamMessage(uid: Int, streamId: Int, data: ByteArray?) {
            runOnUiThread {
                if (data == null) return@runOnUiThread
                try {
                    showMessageBanner(String(data, Charsets.UTF_8))
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = 0xFF0B1220.toInt()
        window.navigationBarColor = 0xFF0B1220.toInt()

        carId = intent.getStringExtra("carId") ?: ""
        appId = intent.getStringExtra("appId")
        channel = intent.getStringExtra("channel")
        token = intent.getStringExtra("token")
        uid = intent.getStringExtra("uid")?.toIntOrNull() ?: 2

        if (appId == null || channel == null || token == null) {
            Toast.makeText(this, "بيانات المكالمة ناقصة", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        buildUi()
        attachMessageListener()
        startRinging()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRinging()
        countdown?.cancel()
        msgListener?.remove()
        if (::msgBanner.isInitialized) msgBanner.removeCallbacks(hideBanner)
    }

    // ================= إشارات Firestore =================

    private fun sendSignal(type: String) {
        if (carId.isEmpty()) return
        try {
            FirebaseFirestore.getInstance()
                .collection("cars").document(carId).collection("signals")
                .add(
                    mapOf(
                        "type" to type,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
        } catch (_: Exception) {
        }
    }

    private fun attachMessageListener() {
        if (carId.isEmpty()) return
        try {
            msgListener = FirebaseFirestore.getInstance()
                .collection("cars").document(carId).collection("messages")
                .addSnapshotListener { snap, _ ->
                    if (snap == null || ended) return@addSnapshotListener
                    for (dc in snap.documentChanges) {
                        if (dc.type == DocumentChange.Type.ADDED) {
                            val text = dc.document.getString("text") ?: continue
                            val ts = dc.document.getTimestamp("createdAt")
                            val fresh = ts == null ||
                                (System.currentTimeMillis() - ts.toDate().time) < 90_000
                            if (fresh) showMessageBanner(text)
                        }
                    }
                }
        } catch (_: Exception) {
        }
    }

    // ================= الواجهة =================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun oval(colors: IntArray): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        orientation = GradientDrawable.Orientation.TL_BR
        setColor(colors[0])
        this.colors = colors
    }

    private fun circleButton(size: Int, colors: IntArray, iconRes: Int): FrameLayout {
        val f = FrameLayout(this)
        f.background = oval(colors)
        f.elevation = dp(8).toFloat()
        val ic = ImageView(this)
        ic.setImageResource(iconRes)
        ic.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        f.addView(ic, FrameLayout.LayoutParams(dp(size / 2), dp(size / 2), Gravity.CENTER))
        f.layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        return f
    }

    private fun pillButton(text: String, bg: Int, fg: Int): Button = Button(this).apply {
        this.text = text
        setTextColor(fg)
        textSize = 14f
        transformationMethod = null
        stateListAnimator = null
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(22).toFloat()
        }
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF0B1220.toInt())

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(24), dp(24), dp(24), dp(24))
        root.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        statePill = TextView(this).apply {
            text = "مكالمة واردة"
            setTextColor(0xFFCBD5E1.toInt())
            textSize = 13f
            background = GradientDrawable().apply {
                setColor(0xFF1C2A42.toInt())
                cornerRadius = dp(20).toFloat()
            }
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        col.addView(
            statePill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(44) }
        )

        // الدائرة المتحركة
        val avatar = FrameLayout(this)
        avatar.background = oval(intArrayOf(0xFF38BDF8.toInt(), 0xFF8B5CF6.toInt()))
        avatar.elevation = dp(10).toFloat()
        val icon = ImageView(this)
        icon.setImageResource(android.R.drawable.ic_menu_call)
        icon.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        avatar.addView(icon, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        col.addView(
            avatar,
            LinearLayout.LayoutParams(dp(150), dp(150)).apply { topMargin = dp(36) }
        )

        val pulseX = ObjectAnimator.ofFloat(avatar, "scaleX", 1f, 1.08f).apply {
            duration = 850
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
        }
        val pulseY = ObjectAnimator.ofFloat(avatar, "scaleY", 1f, 1.08f).apply {
            duration = 850
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
        }
        AnimatorSet().apply {
            playTogether(pulseX, pulseY)
            start()
        }

        val carTitle = TextView(this).apply {
            text = carId
            setTextColor(0xFFF1F5F9.toInt())
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        col.addView(
            carTitle,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(24) }
        )

        val sub = TextView(this).apply {
            text = "شخص يمسح ملصق سيارتك ويريد التواصل معك"
            setTextColor(0xFF94A3B8.toInt())
            textSize = 14f
        }
        col.addView(
            sub,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        msgBanner = TextView(this).apply {
            visibility = View.GONE
            setTextColor(0xFFF1F5F9.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xFF1C2A42.toInt())
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        col.addView(
            msgBanner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        )

        val flex = View(this)
        col.addView(flex, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // أزرار القبول والرفض
        incomingControls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val accept = circleButton(
            84,
            intArrayOf(0xFF22C55E.toInt(), 0xFF15803D.toInt()),
            android.R.drawable.ic_menu_call
        )
        accept.setOnClickListener { acceptCall() }
        incomingControls.addView(accept)

        incomingControls.addView(View(this), LinearLayout.LayoutParams(dp(48), dp(1)))

        val reject = circleButton(
            84,
            intArrayOf(0xFFEF4444.toInt(), 0xFFB91C1C.toInt()),
            android.R.drawable.ic_menu_close_clear_cancel
        )
        reject.setOnClickListener { endCall("تم رفض المكالمة") }
        incomingControls.addView(reject)

        col.addView(
            incomingControls,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // واجهة المكالمة الجارية
        activeControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        statusText = TextView(this).apply {
            text = "جارٍ الاتصال..."
            setTextColor(0xFFCBD5E1.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
        }
        activeControls.addView(
            statusText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        timerText = TextView(this).apply {
            text = "02:00"
            setTextColor(0xFFF1F5F9.toInt())
            textSize = 46f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        activeControls.addView(
            timerText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        val btnRow = LinearLayout(this).apply { gravity = Gravity.CENTER }

        msgButton = pillButton("رسالة سريعة", 0xFF1C2A42.toInt(), 0xFFF1F5F9.toInt())
        msgButton.setOnClickListener { showQuickMessages() }
        btnRow.addView(
            msgButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        )

        muteButton = pillButton("كتم الصوت", 0xFF1C2A42.toInt(), 0xFFF1F5F9.toInt())
        muteButton.setOnClickListener { toggleMute() }
        btnRow.addView(
            muteButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        )

        speakerButton = pillButton("المكبر", 0xFF1C2A42.toInt(), 0xFF38BDF8.toInt())
        speakerButton.setOnClickListener { toggleSpeaker() }
        btnRow.addView(
            speakerButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        activeControls.addView(
            btnRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(28) }
        )

        val endBtn = circleButton(
            78,
            intArrayOf(0xFFEF4444.toInt(), 0xFFB91C1C.toInt()),
            android.R.drawable.ic_menu_close_clear_cancel
        )
        endBtn.setOnClickListener { endCall("أنهيت المكالمة") }
        activeControls.addView(
            endBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(28); gravity = Gravity.CENTER }
        )

        col.addView(
            activeControls,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        col.addView(View(this), LinearLayout.LayoutParams(dp(10), dp(36)))
    }

    // ================= الرنين =================

    private fun startRinging() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            if (uri != null) {
                player = MediaPlayer().apply {
                    setDataSource(this@IncomingCallActivity, uri)
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    isLooping = true
                    prepare()
                    start()
                }
            }
        } catch (_: Exception) {
        }
        try {
            vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 800), 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 600, 800), 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopRinging() {
        try {
            player?.stop()
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
    }

    // ================= دورة المكالمة =================

    private fun acceptCall() {
        stopRinging()
        statePill.text = "المكالمة جارية"
        incomingControls.visibility = View.GONE
        activeControls.visibility = View.VISIBLE
        ensurePermissionsThenJoin()
    }

    private fun ensurePermissionsThenJoin() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            pendingJoin = true
            requestPermissions(need.toTypedArray(), 5)
        } else {
            joinChannel()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 5 || !pendingJoin) return
        pendingJoin = false
        val micGranted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (micGranted) joinChannel() else endCall("يجب السماح باستخدام الميكروفون")
    }

    private fun joinChannel() {
        try {
            val config = RtcEngineConfig()
            config.mContext = this
            config.mAppId = appId
            config.mEventHandler = handler
            engine = RtcEngine.create(config)
            engine?.setChannelProfile(Constants.CHANNEL_PROFILE_COMMUNICATION)
            engine?.setEnableSpeakerphone(true)
            engine?.joinChannel(token, channel, null, uid)
        } catch (_: Exception) {
            endCall("تعذر بدء الاتصال")
        }
    }

    private fun createStream() {
        try {
            val cfg = DataStreamConfig().apply {
                ordered = true
                syncWithAudio = false
            }
            streamId = engine?.createDataStream(cfg) ?: -1
        } catch (_: Exception) {
            streamId = -1
        }
    }

    private fun startCountdown() {
        countdown?.cancel()
        countdown = object : CountDownTimer(120_000, 1_000) {
            override fun onTick(ms: Long) {
                val s = (ms / 1000).toInt()
                timerText.text = String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
            }

            override fun onFinish() {
                timerText.text = "00:00"
                endCall("انتهى وقت المكالمة")
            }
        }.start()
    }

    private fun endCall(reason: String) {
        if (ended) return
        ended = true
        sendSignal(if (reason == "تم رفض المكالمة") "reject" else "ended")
        stopRinging()
        countdown?.cancel()
        try {
            engine?.leaveChannel()
        } catch (_: Exception) {
        }

        statePill.text = "المكالمة انتهت"
        statusText.text = reason
        statusText.setTextColor(0xFF94A3B8.toInt())
        timerText.visibility = View.GONE
        incomingControls.visibility = View.GONE
        activeControls.visibility = View.GONE
        msgBanner.visibility = View.GONE

        Thread {
            try {
                Thread.sleep(1800)
                RtcEngine.destroy()
            } catch (_: Exception) {
            }
        }.start()

        window.decorView.postDelayed({ finish() }, 2400)
    }

    // ================= الرسائل السريعة والصوت =================

    private fun showQuickMessages() {
        val options = arrayOf(
            "أنا في الطريق إليك الآن، انتظر قليلاً",
            "من فضلك انتظر دقيقتين ثم أعد الاتصال",
            "لا أستطيع التحدث الآن، أعد المحاولة لاحقاً",
            "من فضلك اترك رسالة ثم غادر بأمان",
            "شكراً لتواصلك معي"
        )
        AlertDialog.Builder(this)
            .setTitle("اختر رسالة سريعة")
            .setItems(options) { _, which -> sendQuickMessage(options[which]) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun sendQuickMessage(text: String) {
        if (engine == null || streamId < 0) {
            toast("الرسائل تعمل أثناء المكالمة فقط")
            return
        }
        try {
            engine?.sendStreamMessage(streamId, text.toByteArray(Charsets.UTF_8))
            toast("تم إرسال الرسالة")
        } catch (_: Exception) {
            toast("تعذر إرسال الرسالة")
        }
    }

    private val hideBanner = Runnable { msgBanner.visibility = View.GONE }

    private fun showMessageBanner(text: String) {
        msgBanner.visibility = View.VISIBLE
        msgBanner.text = "رسالة من المستدعي: $text"
        msgBanner.removeCallbacks(hideBanner)
        msgBanner.postDelayed(hideBanner, 7000)
    }

    private fun toggleMute() {
        muted = !muted
        try {
            engine?.muteLocalAudioStream(muted)
        } catch (_: Exception) {
        }
        muteButton.text = if (muted) "إلغاء الكتم" else "كتم الصوت"
    }

    private fun toggleSpeaker() {
        speakerOn = !speakerOn
        try {
            engine?.setEnableSpeakerphone(speakerOn)
        } catch (_: Exception) {
        }
        speakerButton.text = if (speakerOn) "المكبر" else "السماعة"
        speakerButton.setTextColor(
            if (speakerOn) 0xFF38BDF8.toInt() else 0xFF94A3B8.toInt()
        )
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
