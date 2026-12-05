package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig

class IncomingCallActivity : Activity() {

    private var appId: String? = null
    private var channel: String? = null
    private var token: String? = null
    private var uid = 2
    private var carId = ""

    private var engine: RtcEngine? = null
    private var countdown: CountDownTimer? = null
    private var pendingJoin = false
    private var callStarted = false
    private var ended = false

    private lateinit var carText: TextView
    private lateinit var statusText: TextView
    private lateinit var timerText: TextView
    private lateinit var acceptButton: Button
    private lateinit var rejectButton: Button
    private lateinit var endButton: Button

    private val handler = object : IRtcEngineEventHandler() {
        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            runOnUiThread {
                statusText.text = "متصل — تحدث الآن"
                timerText.visibility = View.VISIBLE
                startCountdown()
            }
        }

        override fun onUserJoined(uid: Int, elapsed: Int) {
            runOnUiThread {
                if (!ended) statusText.text = "متصل — تحدث الآن"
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

        val pad = (16 * resources.displayMetrics.density).toInt()

        val title = TextView(this).apply {
            text = "مكالمة جديدة"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        carText = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.rgb(190, 205, 230))
            gravity = Gravity.CENTER
            setPadding(0, pad / 2, 0, pad)
        }

        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.rgb(235, 235, 245))
            gravity = Gravity.CENTER
            setPadding(0, pad, 0, 0)
        }

        timerText = TextView(this).apply {
            textSize = 32f
            setTextColor(Color.rgb(120, 210, 120))
            gravity = Gravity.CENTER
            setPadding(0, pad, 0, pad)
            visibility = View.GONE
        }

        acceptButton = Button(this).apply {
            text = "قبول المكالمة"
            setOnClickListener { onAcceptClicked() }
        }

        rejectButton = Button(this).apply {
            text = "رفض"
            setOnClickListener {
                ended = true
                statusText.text = "تم الرفض"
                acceptButton.isEnabled = false
                rejectButton.isEnabled = false
                window.decorView.postDelayed({ finish() }, 800)
            }
        }

        endButton = Button(this).apply {
            text = "إنهاء المكالمة"
            visibility = View.GONE
            setOnClickListener { endCall("أنهتَ المكالمة") }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(15, 20, 35))
            setPadding(pad, pad * 4, pad, pad)
        }

        layout.addView(title)
        layout.addView(carText)
        layout.addView(statusText)
        layout.addView(timerText)
        layout.addView(acceptButton)
        layout.addView(rejectButton)
        layout.addView(endButton)
        setContentView(layout)

        applyIntent(intent)
        ensurePermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (callStarted && !ended) return
        applyIntent(intent)
        ended = false
        callStarted = false
        statusText.text = ""
        timerText.visibility = View.GONE
        acceptButton.isEnabled = true
        rejectButton.isEnabled = true
    }

    private fun applyIntent(intent: Intent?) {
        if (intent == null) return
        carId = intent.getStringExtra("carId") ?: ""
        appId = intent.getStringExtra("appId")
        channel = intent.getStringExtra("channel")
        token = intent.getStringExtra("token")
        uid = intent.getStringExtra("uid")?.toIntOrNull() ?: 2
        carText.text = "بخصوص السيارة: $carId"
    }

    private fun onAcceptClicked() {
        if (!ensurePermissions()) {
            pendingJoin = true
            statusText.text = "اسمح بالأذونات المطلوبة"
            return
        }
        startCall()
    }

    private fun ensurePermissions(): Boolean {
        val needed = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return if (needed.isEmpty()) {
            true
        } else {
            requestPermissions(needed.toTypedArray(), 50)
            false
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 50) return
        if (pendingJoin) {
            pendingJoin = false
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startCall()
            } else {
                statusText.text = "لن تعمل المكالمة دون السماح بالميكروفون"
            }
        }
    }

    private fun startCall() {
        if (callStarted) return
        if (appId.isNullOrEmpty() || channel.isNullOrEmpty() || token.isNullOrEmpty()) {
            statusText.text = "بيانات المكالمة ناقصة من الإشعار"
            Toast.makeText(this, "بيانات ناقصة — أرسل محتوى main.ts للمساعد", Toast.LENGTH_LONG).show()
            return
        }

        callStarted = true
        acceptButton.visibility = View.GONE
        rejectButton.visibility = View.GONE
        endButton.visibility = View.VISIBLE
        statusText.text = "جارٍ الاتصال..."
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        try {
            val config = RtcEngineConfig()
            config.mContext = applicationContext
            config.mAppId = appId
            config.mEventHandler = handler
            engine = RtcEngine.create(config)
            engine?.setChannelProfile(Constants.CHANNEL_PROFILE_COMMUNICATION)
            engine?.setEnableSpeakerphone(true)
            engine?.joinChannel(token, channel, null, uid)
        } catch (e: Exception) {
            endCall("فشل بدء الاتصال: ${e.message}")
        }
    }

    private fun startCountdown() {
        countdown?.cancel()
        countdown = object : CountDownTimer(120_000L, 1000L) {
            override fun onTick(ms: Long) {
                val s = (ms / 1000).toInt()
                timerText.text = "الوقت المتبقي: ${s / 60}:${(s % 60).toString().padStart(2, '0')}"
            }

            override fun onFinish() {
                endCall("انتهى الوقت المسموح للمكالمة")
            }
        }.start()
    }

    private fun endCall(message: String) {
        if (ended) return
        ended = true
        countdown?.cancel()
        statusText.text = message
        timerText.visibility = View.GONE
        acceptButton.visibility = View.GONE
        rejectButton.visibility = View.GONE
        endButton.visibility = View.GONE
        try {
            engine?.leaveChannel()
        } catch (_: Exception) {
        }
        window.decorView.postDelayed({
            try {
                RtcEngine.destroy()
            } catch (_: Exception) {
            }
            engine = null
            finish()
        }, 1800)
    }

    override fun onDestroy() {
        super.onDestroy()
        countdown?.cancel()
        try {
            engine?.leaveChannel()
        } catch (_: Exception) {
        }
        try {
            RtcEngine.destroy()
        } catch (_: Exception) {
        }
        engine = null
    }
}
