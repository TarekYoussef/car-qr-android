package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine

class IncomingCallActivity : Activity() {

    private var engine: RtcEngine? = null
    private var ringPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var timer: CountDownTimer? = null
    private var answered = false
    private var ended = false

    private lateinit var carText: TextView
    private lateinit var statusText: TextView
    private lateinit var timerText: TextView
    private lateinit var btnAnswer: Button
    private lateinit var btnDecline: Button
    private lateinit var btnEnd: Button

    private var carId = ""
    private var channel = ""
    private var appId = ""
    private var token = ""
    private var uid = 2
    private var expiresIn = 120

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT < 27) {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        carId = intent.getStringExtra("carId") ?: ""
        channel = intent.getStringExtra("channel") ?: ""
        appId = intent.getStringExtra("appId") ?: ""
        token = intent.getStringExtra("token") ?: ""
        uid = intent.getStringExtra("uid")?.toIntOrNull() ?: 2
        expiresIn = intent.getIntExtra("expiresIn", 120)

        val pad = (16 * resources.displayMetrics.density).toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }

        carText = TextView(this).apply {
            text = "مكالمة واردة بخصوص سيارتك\n$carId"
            textSize = 22f
            gravity = Gravity.CENTER
        }

        timerText = TextView(this).apply {
            textSize = 40f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }

        statusText = TextView(this).apply {
            text = "جارٍ الرنين..."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, pad, 0, 0)
        }

        btnAnswer = Button(this).apply {
            text = "رد"
            setOnClickListener { onAnswer() }
        }

        btnDecline = Button(this).apply {
            text = "رفض"
            setOnClickListener { finishCall("رُفضت المكالمة") }
        }

        btnEnd = Button(this).apply {
            text = "إنهاء المكالمة"
            visibility = View.GONE
            setOnClickListener { finishCall("أنهيتَ المكالمة") }
        }

        layout.addView(carText)
        layout.addView(timerText)
        layout.addView(statusText)
        layout.addView(btnAnswer)
        layout.addView(btnDecline)
        layout.addView(btnEnd)
        setContentView(layout)

        startRinging()
    }

    private fun startRinging() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringPlayer = MediaPlayer(this).apply {
                setDataSource(this@IncomingCallActivity, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) { /* الجهاز بلا نغمة — نكمل */ }
        try {
            vibrator = getSystemService(Vibrator::class.java)
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(600, 400), 0))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(longArrayOf(600, 400), 0)
                }
            }
        } catch (e: Exception) { }
    }

    private fun stopRinging() {
        try { ringPlayer?.stop(); ringPlayer?.release() } catch (e: Exception) { }
        ringPlayer = null
        try { vibrator?.cancel() } catch (e: Exception) { }
    }

    private fun onAnswer() {
        if (answered || ended) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCall()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startCall()
            else finishCall("بدون إذن الميكروفون لا يمكن إتمام المكالمة")
        }
    }

    private fun startCall() {
        if (answered || ended) return
        answered = true
        stopRinging()

        btnAnswer.visibility = View.GONE
        btnDecline.visibility = View.GONE
        btnEnd.visibility = View.VISIBLE
        timerText.visibility = View.VISIBLE
        statusText.text = "جارٍ الاتصال..."

        try {
            engine = RtcEngine.create(applicationContext, appId, handler)
            engine?.enableAudio()
            engine?.setClientRole(IRtcEngineEventHandler.ClientRole.CLIENT_ROLE_BROADCASTER)
            engine?.joinChannel(token, channel, null, uid)
        } catch (e: Exception) {
            finishCall("تعذر بدء الاتصال: ${e.message}")
            return
        }

        timer = object : CountDownTimer(expiresIn * 1000L, 1000) {
            override fun onTick(ms: Long) {
                val s = (ms / 1000).toInt()
                timerText.text = "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
            }
            override fun onFinish() { finishCall("انتهت المدة المسموحة للمكالمة") }
        }.start()
    }

    private val handler = object : IRtcEngineEventHandler() {
        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            runOnUiThread { if (!ended) statusText.text = "المكالمة جارية — تحدث الآن" }
        }
        override fun onError(err: Int) {
            runOnUiThread {
                if (ended) return@runOnUiThread
                if (err == 109 || err == 110) finishCall("انتهت صلاحية المكالمة")
                else finishCall("خطأ في الاتصال (رمز $err)")
            }
        }
        override fun onUserOffline(uid: Int, reason: Int) {
            runOnUiThread { if (!ended) finishCall("انقطع الاتصال بالمارّ") }
        }
    }

    private fun finishCall(reason: String) {
        if (ended) return
        ended = true
        stopRinging()
        timer?.cancel()
        try { engine?.leaveChannel() } catch (e: Exception) { }

        statusText.text = reason
        carText.text = "انتهت المكالمة"
        timerText.visibility = View.GONE
        btnAnswer.visibility = View.GONE
        btnDecline.visibility = View.GONE
        btnEnd.text = "إغلاق"
        btnEnd.setOnClickListener { finish() }
        btnEnd.visibility = View.VISIBLE
    }

    override fun onBackPressed() {
        finishCall("أُغلقت المكالمة")
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRinging()
        timer?.cancel()
        try { RtcEngine.destroy() } catch (e: Exception) { }
        engine = null
    }
}
