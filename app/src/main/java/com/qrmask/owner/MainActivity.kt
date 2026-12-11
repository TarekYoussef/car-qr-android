package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : Activity() {

    // رابط صفحة المتصل - هو نفسه لينك الستيكر اللي بيتنسخ للأعضاء
    private val STICKER_BASE = "https://qrmask.web.app/index.html"

    companion object {
        @Volatile var shownCallId: String? = null
    }

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var uid: String
    private lateinit var cardsBox: LinearLayout
    private val docs = mutableListOf<DocumentSnapshot>()
    private val phones = mutableMapOf<String, String>()
    private var carsReg: ListenerRegistration? = null
    private var callsReg: ListenerRegistration? = null
    private var autoCreateTried = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        val user = auth.currentUser
        if (user == null || !user.isEmailVerified) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish(); return
        }
        uid = user.uid
        Ui.setup(this)

        // صلاحية الإشعارات (أندرويد 13+) - من غيرها مافيش رن والتطبيق مقفول
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(110))
        }

        // رأس الشاشة: الشعار + خروج
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(Ui.text(this, "QR Call", 22f, Ui.GREEN, true).apply { letterSpacing = 0.15f })
        titleBox.addView(Ui.text(this, "أكوادي", 14f, Ui.MUTED))
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroupWrap, 1f))
        val btnLogout = Ui.chip(this, "خروج", Ui.RED).apply {
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener {
                Ui.dialog(this@MainActivity)
                    .setTitle("تسجيل الخروج")
                    .setMessage("لو خرجت مش هتستقبل مكالمات لحد ما تدخل تاني.")
                    .setPositiveButton("خروج") { _, _ ->
                        carsReg?.remove(); callsReg?.remove()
                        auth.signOut()
                        startActivity(Intent(this@MainActivity, AuthActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    }
                    .setNegativeButton("إلغاء", null).show()
            }
        }
        header.addView(btnLogout)
        col.addView(header)

        col.addView(Ui.text(this, "اضغط «نسخ الرابط» وحطه في الـ QR على الستيكر.", 13.5f, Ui.MUTED),
            Ui.lp(this, 14))

        cardsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(cardsBox, Ui.lp(this, 6))

        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        // زر عائم لإضافة كود جديد
        val fab = Ui.button(this, "+  كود جديد").apply { setOnClickListener { addCar() } }
        root.addView(fab, FrameLayout.LayoutParams(-1, -2).apply {
            gravity = Gravity.BOTTOM
            setMargins(dp(18), 0, dp(18), dp(20))
        })

        setContentView(root)
        renderCards()

        listenCars()
        listenIncomingCalls()
        uploadFcmToken()
    }

    private val ViewGroupWrap = android.view.ViewGroup.LayoutParams.WRAP_CONTENT

    // رسم كروت الأكواد
    private fun renderCards() {
        cardsBox.removeAllViews()
        if (docs.isEmpty()) {
            val empty = Ui.card(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
            empty.addView(Ui.text(this, "📱", 40f).apply { gravity = Gravity.CENTER })
            empty.addView(Ui.text(this, "لسه مفيش أكواد", 17f, Ui.INK, true).apply { gravity = Gravity.CENTER })
            empty.addView(Ui.text(this, "جاري إنشاء أول كود لك...", 13.5f, Ui.MUTED).apply { gravity = Gravity.CENTER })
            cardsBox.addView(empty, Ui.lp(this, 14))
            return
        }
        for (d in docs) cardsBox.addView(carCard(d), Ui.lp(this, 14))
    }

    private fun carCard(d: DocumentSnapshot): LinearLayout {
        val card = Ui.card(this)
        val name = d.getString("name") ?: ""
        val phone = phones[d.id]

        // سطر الكود + شارة
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.text(this, d.id, 19f, Ui.GREEN, true).apply { letterSpacing = 0.06f; textDirection = android.view.View.TEXT_DIRECTION_LTR },
            LinearLayout.LayoutParams(0, ViewGroupWrap, 1f))
        val dnd = d.getBoolean("dnd") == true
        val itemType = ItemTypes.of(d.getString("type"))
        top.addView(Ui.text(this, if (dnd) "🔕 عدم الإزعاج" else "● فعّال", 12f,
            if (dnd) 0xFFFBBF24.toInt() else Ui.GREEN, true).apply {
            background = Ui.shape(this@MainActivity,
                if (dnd) 0xFF2A2210.toInt() else 0xFF10281C.toInt(), 20,
                if (dnd) 0xFF6B5A1E.toInt() else 0xFF1E5A38.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        card.addView(top)

        card.addView(Ui.text(this, "${itemType.emoji} ${itemType.label}", 13.5f, Ui.MUTED), Ui.lp(this, 10))
        card.addView(Ui.text(this, if (name.isNotEmpty()) name else "بدون وصف — اضغط تعديل", 15.5f,
            if (name.isNotEmpty()) Ui.INK else Ui.MUTED), Ui.lp(this, 4))
        val phoneTxt = when {
            phone == null -> ""
            phone.isNotEmpty() -> "📱 $phone"
            else -> "📱 لسه مفيش رقم تواصل"
        }
        if (phoneTxt.isNotEmpty()) card.addView(Ui.text(this, phoneTxt, 13.5f, Ui.MUTED), Ui.lp(this, 4))

        // إجراءات واضحة بدل الضغط المطوّل (صفّين)
        fun row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(r: LinearLayout, t: String, fg: Int, click: () -> Unit) {
            val c = Ui.chip(this, t, fg).apply { setOnClickListener { click() } }
            r.addView(c, LinearLayout.LayoutParams(0, ViewGroupWrap, 1f).apply { marginEnd = dp(8) })
        }
        val r1 = row(); val r2 = row()
        add(r1, "🔗 نسخ الرابط", Ui.INK) {
            val link = "$STICKER_BASE?code=${d.id}"
            val cb = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("qr", link))
            Toast.makeText(this, "اتنسخ لينك الستيكر", Toast.LENGTH_SHORT).show()
        }
        add(r1, "⬇️ تحميل QR للطباعة", Ui.GREEN) { downloadQr(d.id, itemType) }
        add(r2, if (dnd) "🔔 إلغاء عدم الإزعاج" else "🔕 عدم الإزعاج", 0xFFFBBF24.toInt()) { toggleDnd(d, dnd) }
        add(r2, "✏️ تعديل", Ui.INK) { editCar(d) }
        add(r2, "🗑 حذف", Ui.RED) { confirmDelete(d.id) }
        card.addView(r1, Ui.lp(this, 14))
        card.addView(r2, Ui.lp(this, 8))
        return card
    }

    // قائمة أكواد المستخدم (لايف) + الميزة: أول كود بينشأ تلقائياً لو الحساب فاضي
    private fun listenCars() {
        carsReg = db.collection("codes")
            .whereEqualTo("owner", uid)
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    Toast.makeText(this, "خطأ قراءة الأكواد: ${e.message}", Toast.LENGTH_LONG).show()
                    return@addSnapshotListener
                }
                docs.clear()
                for (d in snap!!.documents) { docs.add(d); loadPhone(d) }
                renderCards()
                if (docs.isEmpty() && !autoCreateTried) {
                    autoCreateTried = true
                    addCar()
                }
            }
    }

    // وضع عدم الإزعاج لكل كود: المتصل بيشوف "المالك غير متاح" ومفيش رن
    private fun toggleDnd(d: DocumentSnapshot, current: Boolean) {
        db.collection("codes").document(d.id).update("dnd", !current)
            .addOnSuccessListener {
                Toast.makeText(this,
                    if (!current) "تم تفعيل عدم الإزعاج لهذا الكود" else "تم إلغاء عدم الإزعاج",
                    Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "فشل التغيير: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    // صورة QR جاهزة للطباعة
    private fun downloadQr(code: String, type: ItemTypes.T) {
        try {
            val bmp = QrExport.render("$STICKER_BASE?code=$code", code, type)
            val (file, inGallery) = QrExport.save(this, bmp, code)
            Ui.dialog(this)
                .setTitle("QR جاهز للطباعة")
                .setMessage(
                    (if (inGallery) "اتحفظت الصورة في المعرض (مجلد Pictures/QRMask).\n" else "") +
                    "اطبعها بحجم مناسب (A5 أو A6) والصقها على الشيء اللي عايز تحميه (سيارة، حقيبة، دراجة...).")
                .setPositiveButton("طباعة / مشاركة") { _, _ -> QrExport.share(this, file) }
                .setNegativeButton("تم", null)
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر إنشاء الـ QR: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // رقم التليفون بيتخزن في مستند خاص (codes/{code}/private/info) - المالك بس يقراه
    // عشان صفحة المتصل (اللي بتقرأ مستند الكود علناً) ما تقدرش تشوفه
    private fun privRef(code: String) =
        db.collection("codes").document(code).collection("private").document("info")

    // تحميل الرقم من المستند الخاص + ترحيل تلقائي للأرقام القديمة اللي كانت في مستند الكود العلني
    private fun loadPhone(d: DocumentSnapshot) {
        val legacy = d.getString("phone") ?: ""
        if (legacy.isNotEmpty()) {
            privRef(d.id).set(mapOf("phone" to legacy)).addOnSuccessListener {
                db.collection("codes").document(d.id).update("phone", FieldValue.delete())
            }
        }
        privRef(d.id).get().addOnSuccessListener { p ->
            phones[d.id] = p.getString("phone") ?: legacy
            renderCards()
        }
    }

    // إنشاء كود جديد تلقائي (QR-XXXXXX) مع ملف فارغ يعدله صاحبه
    private fun addCar() {
        val code = newCode()
        val data = hashMapOf<String, Any>(
            "owner" to uid,
            "name" to "",
            "message" to "",
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("codes").document(code).set(data)
            .addOnSuccessListener {
                Toast.makeText(this, "اتأنشأ الكود: $code", Toast.LENGTH_LONG).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "فشل إنشاء الكود: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun newCode(): String {
        // من غير الحروف اللي بتتشابه (O/0 و I/1 و L/1)
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        val r = java.security.SecureRandom()
        val sb = StringBuilder("QR-")
        repeat(6) { sb.append(alphabet[r.nextInt(alphabet.length)]) }
        return sb.toString()
    }

    private fun editCar(d: DocumentSnapshot) {
        privRef(d.id).get().addOnCompleteListener { t ->
            val phone = (if (t.isSuccessful) t.result?.getString("phone") else null)
                ?: d.getString("phone") ?: ""
            showEditDialog(d, phone)
        }
    }

    private fun showEditDialog(d: DocumentSnapshot, currentPhone: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val edName  = Ui.input(this, "وصف الشيء (مثال: تويوتا بيضاء / حقيبة سوداء)").apply { setText(d.getString("name") ?: "") }
        val edPhone = Ui.input(this, "رقم التواصل").apply { setText(currentPhone); inputType = android.text.InputType.TYPE_CLASS_PHONE }
        val edMsg   = Ui.input(this, "رسالة تظهر للمتصل").apply { setText(d.getString("message") ?: "") }
        var selType = ItemTypes.of(d.getString("type"))
        val btnType = Ui.chip(this, "${selType.emoji} ${selType.label}  ▾", Ui.INK)
        btnType.setOnClickListener {
            Ui.dialog(this)
                .setTitle("نوع الشيء")
                .setItems(ItemTypes.all.map { "${it.emoji}  ${it.label}" }.toTypedArray()) { _, i ->
                    selType = ItemTypes.all[i]
                    btnType.text = "${selType.emoji} ${selType.label}  ▾"
                }
                .show()
        }
        box.addView(Ui.text(this, "نوع الشيء", 12.5f, Ui.MUTED), Ui.lp(this, 4))
        box.addView(btnType, Ui.lp(this, 10))
        box.addView(edName, Ui.lp(this, 6)); box.addView(edPhone, Ui.lp(this, 10)); box.addView(edMsg, Ui.lp(this, 10))

        Ui.dialog(this)
            .setTitle("تعديل ${d.id}")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val newPhone = edPhone.text.toString().trim()
                privRef(d.id).set(mapOf("phone" to newPhone))
                    .continueWithTask {
                        db.collection("codes").document(d.id)
                            .update(
                                "name", edName.text.toString().trim(),
                                "message", edMsg.text.toString().trim(),
                                "type", selType.key,
                                "phone", FieldValue.delete()
                            )
                    }
                    .addOnSuccessListener {
                        phones[d.id] = newPhone
                        Toast.makeText(this, "اتحفظ التعديل", Toast.LENGTH_SHORT).show()
                    }
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "فشل الحفظ: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmDelete(code: String) {
        Ui.dialog(this)
            .setTitle("حذف الكود $code")
            .setMessage("هيتشال نهائي والمتصل مش هيعرف يوصل بيك بعد كده. متأكد؟")
            .setPositiveButton("حذف") { _, _ ->
                privRef(code).delete().continueWithTask { db.collection("codes").document(code).delete() }
                    .addOnSuccessListener { Toast.makeText(this, "اتحذف", Toast.LENGTH_SHORT).show() }
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "فشل الحذف: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // الرن: أول ما المتصل يدوس اتصال على صفحة الويب بتتكتب مكالمة ringing هنا
    private fun listenIncomingCalls() {
        callsReg = db.collection("calls")
            .whereEqualTo("ownerUid", uid)
            .whereEqualTo("status", "ringing")
            .addSnapshotListener { snap, e ->
                if (e != null || snap == null) return@addSnapshotListener
                val doc = snap.documents.firstOrNull() ?: return@addSnapshotListener
                if (MainActivity.shownCallId == doc.id) return@addSnapshotListener
                MainActivity.shownCallId = doc.id
                val i = Intent(this, IncomingCallActivity::class.java)
                i.putExtra("callId", doc.id)
                i.putExtra("code", doc.getString("code") ?: "")
                startActivity(i)
            }
    }

    // رفع توكن الإشعارات (FCM) مع إظهار النجاح أو الفشل
    private fun uploadFcmToken() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                FirebaseFirestore.getInstance().collection("tokens").document(uid)
                    .set(mapOf("token" to token, "updatedAt" to FieldValue.serverTimestamp()))
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "فشل رفع التوكن: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "فشل جلب التوكن: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    // طلب الصلاحيات تلقائياً (أندرويد مش بيسمح بتفعيلها بصمت - بتظهر شاشة موافقة نظام بضغطة واحدة)
    // بيتسلسلوا: كل ما المستخدم يرجع من شاشة، نطلب اللي بعدها. أقصى 3 محاولات لكل صلاحية عشان ما نزعجش المستخدم
    override fun onResume() {
        super.onResume()
        if (auth.currentUser == null) return
        requestRingPermissions()
    }

    private fun requestRingPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return  // لسه نافذة الإشعارات - نستنى

        val prefs = getSharedPreferences("qrmask_perm", MODE_PRIVATE)

        // 0) "العرض فوق التطبيقات": من غيرها أندرويد بيمنع فتح شاشة المكالمة من الخلفية
        //    والتليفون شغال (بيظهر إشعار صغير بس) - ومعاها الشاشة بتفتح كاملة فوق أي تطبيق
        if (!android.provider.Settings.canDrawOverlays(this) && prefs.getInt("overlay", 0) < 3) {
            prefs.edit().putInt("overlay", prefs.getInt("overlay", 0) + 1).apply()
            try {
                startActivity(Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
                return
            } catch (_: Exception) {}
        }

        // 1) استثناء البطارية
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName) && prefs.getInt("battery", 0) < 3) {
            prefs.edit().putInt("battery", prefs.getInt("battery", 0) + 1).apply()
            try {
                startActivity(Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
                return
            } catch (_: Exception) {}
        }

        // 2) إشعار ملء الشاشة (أندرويد 14+)
        if (Build.VERSION.SDK_INT >= 34) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (!nm.canUseFullScreenIntent() && prefs.getInt("fsi", 0) < 3) {
                prefs.edit().putInt("fsi", prefs.getInt("fsi", 0) + 1).apply()
                try {
                    startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }
        }
    }

    override fun onDestroy() {
        carsReg?.remove(); callsReg?.remove()
        super.onDestroy()
    }
}
