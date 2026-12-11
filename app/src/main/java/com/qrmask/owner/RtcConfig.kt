package com.qrmask.owner

import org.webrtc.PeerConnection

/**
 * إعدادات الاتصال الصوتي.
 * STUN لوحده بيفشل كتير بين شبكات الموبايل (CGNAT) -> صوت صامت أو "تعذر توصيل الصوت".
 * سيرفر TURN بيحل المشكلة دي. سجّل مجاناً (مثلاً metered.ca → Open Relay) وحط البيانات هنا
 * ونفس البيانات في index.html. لو سيبتهم فاضيين هيشتغل STUN بس.
 */
object RtcConfig {
    // مثال: listOf("turn:standard.relay.metered.ca:80", "turn:standard.relay.metered.ca:443?transport=tcp")
    val TURN_URLS: List<String> = emptyList()
    const val TURN_USERNAME = ""
    const val TURN_CREDENTIAL = ""

    fun iceServers(): List<PeerConnection.IceServer> {
        val list = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        if (TURN_URLS.isNotEmpty() && TURN_USERNAME.isNotEmpty()) {
            list.add(
                PeerConnection.IceServer.builder(TURN_URLS)
                    .setUsername(TURN_USERNAME)
                    .setPassword(TURN_CREDENTIAL)
                    .createIceServer()
            )
        }
        return list
    }
}
