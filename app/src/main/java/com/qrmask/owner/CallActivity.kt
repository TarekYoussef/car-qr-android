package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

class CallActivity : Activity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var callId: String

    private lateinit var tvStatus: TextView
    private lateinit var msgBox: LinearLayout
    private lateinit var msgScroll: ScrollView
    private lateinit var edMsg: EditText

    private lateinit var egl: EglBase
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var signalsReg: ListenerRegistration? = null
    private var messagesReg: ListenerRegistration? = null
    private var callReg: ListenerRegistration? = null
    private var localAudio: AudioTrack? = null
    private var muted = false
    private var ending = false
    private val pendingIce = mutableListOf<IceCandidate>()
    private var remoteSet = false
    private val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        val user = auth.currentUser
        if (user == null || !user.isEmailVerified) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish(); return
        }
        callId = intent.getStringExtra("callId") ?: ""
        if (callId.isEmpty()) { finish(); return }

        Ui.setup(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // صلاحية المايك
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        }

        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        startCallService()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        // بطاقة الحالة: نقطة + حالة + مدة
        val statusCard = Ui.card(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val sRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dot = View(this).apply { background = Ui.circle(Ui.GREEN) }
        sRow.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
        tvStatus = Ui.text(this, "جاري توصيل الصوت...", 15f, Ui.INK, true)
        sRow.addView(tvStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val chrono = Chronometer(this).apply {
            setTextColor(Ui.GREEN); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            textDirection = View.TEXT_DIRECTION_LTR
            base = SystemClock.elapsedRealtime(); start()
        }
        sRow.addView(chrono)
        statusCard.addView(sRow)
        root.addView(statusCard)
        android.animation.ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.2f).apply {
            duration = 800; repeatCount = android.animation.ObjectAnimator.INFINITE
            repeatMode = android.animation.ObjectAnimator.REVERSE; start()
        }

        // الرسائل كفقاعات
        msgScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        msgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        msgScroll.addView(msgBox)
        root.addView(msgScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })

        // ردود سريعة
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (q in listOf("جاي حالاً", "دقيقة وأوصل", "استنى شوية", "شكراً")) {
            chipsRow.addView(Ui.chip(this, q).apply {
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener { sendMsg(q) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipsRow)
        }, Ui.lp(this, 4))

        // حقل الرسالة + إرسال
        val sendRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        edMsg = Ui.input(this, "اكتب رسالة للمتصل...")
        sendRow.addView(edMsg, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        val btnSend = Ui.button(this, "إرسال", size = 14f).apply { setOnClickListener { sendMsg(edMsg.text.toString()) } }
        sendRow.addView(btnSend, LinearLayout.LayoutParams(-2, -2))
        root.addView(sendRow, Ui.lp(this, 10))

        // التحكم: مكبر الصوت + إنهاء
        val ctrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnSpeaker = Ui.button(this, "🔊 مكبر الصوت", Ui.CARD2, Ui.INK, Ui.LINE, 14.5f)
        btnSpeaker.setOnClickListener {
            am.isSpeakerphoneOn = !am.isSpeakerphoneOn
            val on = am.isSpeakerphoneOn
            btnSpeaker.text = if (on) "🔊 المكبر شغال" else "🔊 مكبر الصوت"
            btnSpeaker.background = Ui.ripple(this, Ui.shape(this, if (on) 0xFF1D3A28.toInt() else Ui.CARD2, 16,
                if (on) 0xFF2F6B45.toInt() else Ui.LINE))
        }
        val btnMute = Ui.button(this, "🎤 كتم الصوت", Ui.CARD2, Ui.INK, Ui.LINE, 14.5f)
        btnMute.setOnClickListener {
            muted = !muted
            localAudio?.setEnabled(!muted)
            btnMute.text = if (muted) "🔇 الميكروفون مكتوم" else "🎤 كتم الصوت"
            btnMute.background = Ui.ripple(this, Ui.shape(this, if (muted) 0xFF3A1D1D.toInt() else Ui.CARD2, 16,
                if (muted) 0xFF6B2F2F.toInt() else Ui.LINE))
        }
        val btnEnd = Ui.button(this, "إنهاء المكالمة", Ui.RED, Color.WHITE, size = 15f)
        btnEnd.setOnClickListener { endCall(true) }
        ctrl.addView(btnMute, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        ctrl.addView(btnSpeaker, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(ctrl, Ui.lp(this, 12))
        root.addView(btnEnd, Ui.lp(this, 8))

        setContentView(root)

        initWebrtc()
        listenSignals()
        listenMessages()
        listenCallStatus()
        // أمان: لو المتصل قفل بدون ما توصل إشارة، المكالمة بتتقفل تلقائياً بعد المدة المسموحة (دقيقتين + مهلة صغيرة)
        timeoutHandler.postDelayed({ if (!ending) endCall(true) }, 130_000)
    }

    // لما المتصل ينهي المكالمة أو تنتهي مدتها من صفحة الويب -> نقفل هنا تلقائياً
    private fun listenCallStatus() {
        callReg = db.collection("calls").document(callId).addSnapshotListener { snap, e ->
            if (e != null || snap == null || ending) return@addSnapshotListener
            val st = snap.getString("status") ?: ""
            if (st == "ended" || st == "rejected") {
                Toast.makeText(this, "انتهت المكالمة", Toast.LENGTH_SHORT).show()
                endCall(false)
            }
        }
    }

    // ============ WebRTC: الاتصال الصوتي (الجهاز ده بيجاوب - المتصل هو اللي بيطلب) ============
    private fun initWebrtc() {
        egl = EglBase.create()
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()

        val audioSource: AudioSource = factory!!.createAudioSource(MediaConstraints())
        val audioTrack: AudioTrack = factory!!.createAudioTrack("audio0", audioSource)
        localAudio = audioTrack

        val config = PeerConnection.RTCConfiguration(RtcConfig.iceServers())
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN

        peer = factory!!.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                writeSignal("candidate", mapOf(
                    "sdpMid" to c.sdpMid,
                    "sdpMLineIndex" to c.sdpMLineIndex,
                    "candidate" to c.sdp
                ))
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                runOnUiThread {
                    tvStatus.text = when (state) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED ->
                            "المكالمة متصلة - اتكلم براحتك"
                        PeerConnection.IceConnectionState.FAILED ->
                            "تعذر توصيل الصوت - استخدم الرسائل السريعة"
                        PeerConnection.IceConnectionState.DISCONNECTED -> "الاتصال ضعيف... بنحاول نرجّعه"
                        PeerConnection.IceConnectionState.CLOSED -> "اتقفلت قناة الصوت"
                        else -> "جاري توصيل الصوت..."
                    }
                }
            }
            override fun onSignalingChange(p: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p: Boolean) {}
            override fun onIceGatheringChange(p: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p: Array<out IceCandidate>?) {}
            override fun onAddStream(p: MediaStream?) {}
            override fun onRemoveStream(p: MediaStream?) {}
            override fun onDataChannel(p: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(p: RtpReceiver?, p2: Array<out MediaStream>?) {}
        })
        peer?.addTrack(audioTrack, listOf("audio-stream"))
    }

    // ============ إشارات WebRTC عبر Firestore ============
    private fun listenSignals() {
        signalsReg = db.collection("calls").document(callId)
            .collection("signals").addSnapshotListener { snap, e ->
                if (e != null || snap == null) return@addSnapshotListener
                for (ch in snap.documentChanges) {
                    if (ch.type != DocumentChange.Type.ADDED) continue
                    val d = ch.document
                    if (d.getString("from") == "owner") continue // إشاراتنا مش محتاجينها
                    when (d.getString("type")) {
                        "bye" -> { if (!ending) endCall(false) }
                        "offer" -> {
                            val sdp = SessionDescription(
                                SessionDescription.Type.OFFER, d.getString("sdp") ?: "")
                            peer?.setRemoteDescription(object : SdpObserver {
                                override fun onCreateSuccess(p: SessionDescription?) {}
                                override fun onSetSuccess() {
                                    // الـ candidates ممكن توصل قبل الـ offer (ترتيب Firestore مش مضمون) -> بنخزنها ونطبقها بعد الـ offer
                                    remoteSet = true
                                    pendingIce.forEach { peer?.addIceCandidate(it) }
                                    pendingIce.clear()
                                    makeAnswer()
                                }
                                override fun onCreateFailure(p: String?) {}
                                override fun onSetFailure(p: String?) {}
                            }, sdp)
                        }
                        "candidate" -> {
                            val c = IceCandidate(
                                d.getString("sdpMid"),
                                (d.getLong("sdpMLineIndex") ?: 0L).toInt(),
                                d.getString("candidate") ?: "")
                            if (remoteSet) peer?.addIceCandidate(c) else pendingIce.add(c)
                        }
                    }
                }
            }
    }

    private fun makeAnswer() {
        peer?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) {
                peer?.setLocalDescription(object : SdpObserver {
                    override fun onCreateSuccess(p: SessionDescription?) {}
                    override fun onSetSuccess() {
                        writeSignal("answer", mapOf("sdp" to sdp.description))
                    }
                    override fun onCreateFailure(p: String?) {}
                    override fun onSetFailure(p: String?) {}
                }, sdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(p: String?) {}
            override fun onSetFailure(p: String?) {}
        }, MediaConstraints())
    }

    private fun writeSignal(type: String, payload: Map<String, Any?>) {
        val data = HashMap<String, Any>()
        data["from"] = "owner"
        data["type"] = type
        for ((k, v) in payload) if (v != null) data[k] = v
        db.collection("calls").document(callId).collection("signals").add(data)
    }

    // ============ الرسائل السريعة من الطرفين ============
    private fun listenMessages() {
        messagesReg = db.collection("calls").document(callId)
            .collection("messages").orderBy("createdAt").addSnapshotListener { snap, e ->
                if (e != null || snap == null) return@addSnapshotListener
                msgBox.removeAllViews()
                for (d in snap.documents) {
                    val mine = (d.getString("from") ?: "") == "owner"
                    val text = d.getString("text") ?: ""
                    val bubble = Ui.text(this, text, 14.5f, if (mine) 0xFFC9F7DD.toInt() else Ui.INK).apply {
                        background = Ui.shape(this@CallActivity, if (mine) 0xFF12331F.toInt() else Ui.CARD2, 16,
                            if (mine) 0xFF1E5A38.toInt() else Ui.LINE)
                        setPadding(dp(14), dp(9), dp(14), dp(9))
                        maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
                    }
                    msgBox.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                        topMargin = dp(6)
                        gravity = if (mine) Gravity.START else Gravity.END
                    })
                }
                msgScroll.post { msgScroll.fullScroll(View.FOCUS_DOWN) }
            }
    }

    private fun sendMsg(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val m = hashMapOf<String, Any>(
            "from" to "owner",
            "text" to t,
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("calls").document(callId).collection("messages").add(m)
        edMsg.setText("")
    }

    // خدمة المكالمة الجارية: تخلّي المايك شغال والتطبيق حي لما تفتح تطبيق تاني
    private fun startCallService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            val i = Intent(this, CallForegroundService::class.java)
                .putExtra(CallForegroundService.EXTRA_CALL_ID, callId)
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {}
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == 100 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCallService()
    }

    // الرجوع للمكالمة من الإشعار / زر "إنهاء" في الإشعار
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("hangup", false)) endCall(true)
    }

    // ============ إنهاء المكالمة ============
    private fun endCall(updateStatus: Boolean) {
        if (ending) return
        ending = true
        timeoutHandler.removeCallbacksAndMessages(null)
        callReg?.remove(); callReg = null
        signalsReg?.remove(); signalsReg = null
        messagesReg?.remove(); messagesReg = null
        try { peer?.close() } catch (e: Exception) {}
        peer = null
        try { factory?.dispose() } catch (e: Exception) {}
        factory = null
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {}
        try { stopService(Intent(this, CallForegroundService::class.java)) } catch (e: Exception) {}
        if (updateStatus) {
            db.collection("calls").document(callId)
                .update("status", "ended", "updatedAt", FieldValue.serverTimestamp())
        }
        finish()
    }

    override fun onBackPressed() {
        // الرجوع = تصغير المكالمة (بتفضل شغالة). الإنهاء بزر "إنهاء" بس
        moveTaskToBack(true)
    }

    override fun onDestroy() {
        endCall(false)
        super.onDestroy()
    }
}
