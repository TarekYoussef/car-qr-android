package com.qrmask.owner

/** أنواع الأشياء اللي ممكن تتحط عليها ستيكر QR Call */
object ItemTypes {
    data class T(val key: String, val emoji: String, val label: String, val owned: String)

    val all = listOf(
        T("car", "🚗", "سيارة", "سيارتك"),
        T("bag", "🎒", "حقيبة", "حقيبتك"),
        T("bike", "🚲", "دراجة", "دراجتك"),
        T("keys", "🔑", "مفاتيح", "مفاتيحك"),
        T("pet", "🐾", "حيوان أليف", "حيوانك الأليف"),
        T("home", "🏠", "منزل / باب", "منزلك"),
        T("other", "📦", "أخرى", "أغراضك")
    )

    fun of(key: String?): T = all.firstOrNull { it.key == key } ?: all.last()
}
