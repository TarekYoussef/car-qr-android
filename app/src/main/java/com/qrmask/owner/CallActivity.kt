package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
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
    private lateinit var msgsList: ListView
    private lateinit var edMsg: EditText
    private lateinit var adapter: ArrayAdapter<String>
    private val rows = mutableListOf<String>()

    private lateinit var egl: EglBase
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var signalsReg: ListenerRegistration? = null
    private var messagesReg: ListenerRegistration? = null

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

        title = "مكالمة من متصل الستيكر"

        // صلاحية المايك
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        }

        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        tvStatus = TextView(this).apply {
            text = "جاري توصيل الصوت..."
            textSize = 16f
            setPadding(0, dp(8), 0, dp(12))
        }
        box.addView(tvStatus)

        msgsList = ListView(this)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, rows)
        msgsList.adapter = adapter
        box.addView(msgsList)

        edMsg = EditText(this).apply { hint = "رسالة سريعة للمتصل..." }
        box.addView(edMsg)

        val btnSend = Button(this).apply { text = "إرسال الرسالة" }
        btnSend.setOnClickListener { sendMsg() }
        box.addView(btnSend)

        val btnSpeaker = Button(this).apply { text = "تشغيل مكبر الصوت" }
        btnSpeaker.setOnClickListener {
            am.isSpeakerphoneOn = !am.isSpeakerphoneOn
            btnSpeaker.text = if (am.isSpeakerphoneOn) "إيقاف مكبر الصوت" else "تشغيل مكبر الصوت"
        }
        box.addView(btnSpeaker)

        val btnEnd = Button(this).apply { text = "إنهاء المكالمة" }
        btnEnd.setOnClickListener { endCall(true) }
        box.addView(btnEnd)

        setContentView(box)

        initWebrtc()
        listenSignals()
        listenMessages()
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

        val config = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        )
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
                        "offer" -> {
                            val sdp = SessionDescription(
                                SessionDescription.Type.OFFER, d.getString("sdp") ?: "")
                            peer?.setRemoteDescription(object : SdpObserver {
                                override fun onCreateSuccess(p: SessionDescription?) {}
                                override fun onSetSuccess() { makeAnswer() }
                                override fun onCreateFailure(p: String?) {}
                                override fun onSetFailure(p: String?) {}
                            }, sdp)
                        }
                        "candidate" -> {
                            val c = IceCandidate(
                                d.getString("sdpMid"),
                                (d.getLong("sdpMLineIndex") ?: 0L).toInt(),
                                d.getString("candidate") ?: "")
                            peer?.addIceCandidate(c)
                        }
                        "bye" -> {
                            // المتصل قفل المكالمة من عنده — ننهي فوراً
                            runOnUiThread { endCall(true) }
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
                rows.clear()
                for (d in snap.documents) {
                    val from = d.getString("from") ?: "?"
                    val text = d.getString("text") ?: ""
                    rows.add(if (from == "owner") "أنت: $text" else "المتصل: $text")
                }
                adapter.notifyDataSetChanged()
                if (rows.isNotEmpty()) msgsList.setSelection(rows.size - 1)
            }
    }

    private fun sendMsg() {
        val t = edMsg.text.toString().trim()
        if (t.isEmpty()) return
        val m = hashMapOf<String, Any>(
            "from" to "owner",
            "text" to t,
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("calls").document(callId).collection("messages").add(m)
        edMsg.setText("")
    }

    // ============ إنهاء المكالمة ============
    private fun endCall(updateStatus: Boolean) {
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
        if (updateStatus) {
            db.collection("calls").document(callId)
                .update("status", "ended", "updatedAt", FieldValue.serverTimestamp())
        }
        finish()
    }

    override fun onBackPressed() {
        // الرجوع = إنهاء المكالمة (عشان صفحة المتصل ما تفضلش مستنية)
        endCall(true)
    }

    override fun onDestroy() {
        endCall(false)
        super.onDestroy()
    }
}
