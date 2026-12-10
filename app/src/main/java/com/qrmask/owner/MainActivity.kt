package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.core.content.ContextCompat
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
    private lateinit var listView: ListView
    private lateinit var adapter: ArrayAdapter<String>
    private val rows = mutableListOf<String>()
    private val docs = mutableListOf<DocumentSnapshot>()
    private var carsReg: ListenerRegistration? = null
    private var callsReg: ListenerRegistration? = null
    private var autoCreateTried = false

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
        uid = user.uid
        title = "أكواد سياراتي"

        // صلاحية الإشعارات (أندرويد 13+) - من غيرها مافيش رن والتطبيق مقفول
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        box.addView(TextView(this).apply {
            text = "دوس على أي كود لنسخ لينك الستيكر.\nضغط مطوّل على الكود = تعديل أو حذف."
            setPadding(0, dp(4), 0, dp(8))
        })

        // حماية الرن: استثناء التطبيق من قيود البطارية - أهم إعداد عشان الرن يشتغل والتطبيق مقفول
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            box.addView(Button(this).apply {
                text = "خطوة مهمة: فعّل حماية الرن (اضغط ووافق)"
                setOnClickListener {
                    try {
                        startActivity(Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")))
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity,
                            "افتح إعدادات البطارية واعمل استثناء لتطبيق QR Mask",
                            Toast.LENGTH_LONG).show()
                    }
                }
            })
        }

        // أندرويد 14+: صلاحية إشعار ملء الشاشة (شاشة الرن فوق القفل) لازم تتفعل يدوياً
        if (Build.VERSION.SDK_INT >= 34) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (!nm.canUseFullScreenIntent()) {
                box.addView(Button(this).apply {
                    text = "فعّل ظهور المكالمة فوق الشاشة المقفولة"
                    setOnClickListener {
                        try {
                            startActivity(Intent(
                                android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                Uri.parse("package:$packageName")))
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity,
                                "افتح: الإعدادات ← التطبيقات ← QR Mask ← الإشعارات",
                                Toast.LENGTH_LONG).show()
                        }
                    }
                })
            }
        }

        val btnAdd = Button(this).apply { text = "إضافة كود سيارة جديد" }
        btnAdd.setOnClickListener { addCar() }
        box.addView(btnAdd)

        listView = ListView(this)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, rows)
        listView.adapter = adapter
        box.addView(listView)

        val btnLogout = Button(this).apply { text = "تسجيل خروج" }
        btnLogout.setOnClickListener {
            carsReg?.remove(); callsReg?.remove()
            auth.signOut()
            startActivity(Intent(this, AuthActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        }
        box.addView(btnLogout)

        setContentView(box)

        listView.setOnItemClickListener { _, _, pos, _ ->
            val d = docs.getOrNull(pos) ?: return@setOnItemClickListener
            val link = "$STICKER_BASE?code=${d.id}"
            val cb = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("qr", link))
            Toast.makeText(this, "اتنسخ لينك الستيكر:\n$link", Toast.LENGTH_LONG).show()
        }

        listView.setOnItemLongClickListener { _, _, pos, _ ->
            val d = docs.getOrNull(pos) ?: return@setOnItemLongClickListener true
            showItemMenu(d)
            true
        }

        // خدمة الرن الدائمة - تراقب المكالمات الواردة حتى والتطبيق مقفول تماماً
        ContextCompat.startForegroundService(this, Intent(this, RingService::class.java))

        listenCars()
        listenIncomingCalls()
        uploadFcmToken()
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
                rows.clear(); docs.clear()
                for (d in snap!!.documents) {
                    docs.add(d)
                    val phone = d.getString("phone") ?: ""
                    val name  = d.getString("name") ?: ""
                    rows.add(
                        "الكود: ${d.id}" +
                        (if (name.isNotEmpty()) "\n$name" else "") +
                        (if (phone.isNotEmpty()) "\nتواصل: $phone" else "\nلسه مفيش رقم - ضغط مطوّل وعدّل")
                    )
                }
                adapter.notifyDataSetChanged()
                if (rows.isEmpty() && !autoCreateTried) {
                    autoCreateTried = true
                    addCar()
                }
            }
    }

    // إنشاء كود جديد تلقائي (CAR-XXXXXX) مع ملف فارغ يعدله صاحبه
    private fun addCar() {
        val code = newCode()
        val data = hashMapOf<String, Any>(
            "owner" to uid,
            "name" to "",
            "phone" to "",
            "message" to "",
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("codes").document(code).set(data)
            .addOnSuccessListener {
                Toast.makeText(this, "اتأنشأ الكود: $code - دوس عليه لنسخ اللينك", Toast.LENGTH_LONG).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "فشل إنشاء الكود: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun newCode(): String {
        // من غير الحروف اللي بتتشابه (O/0 و I/1 و L/1)
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        val r = java.security.SecureRandom()
        val sb = StringBuilder("CAR-")
        repeat(6) { sb.append(alphabet[r.nextInt(alphabet.length)]) }
        return sb.toString()
    }

    private fun showItemMenu(d: DocumentSnapshot) {
        val code = d.id
        val options = arrayOf("تعديل بيانات العربية", "نسخ لينك الستيكر", "حذف الكود")
        AlertDialog.Builder(this)
            .setTitle("الكود: $code")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> editCar(d)
                    1 -> {
                        val link = "$STICKER_BASE?code=$code"
                        val cb = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cb.setPrimaryClip(ClipData.newPlainText("qr", link))
                        Toast.makeText(this, "اتنسخ:\n$link", Toast.LENGTH_LONG).show()
                    }
                    2 -> confirmDelete(code)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun editCar(d: DocumentSnapshot) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val edName  = EditText(this).apply { hint = "بيانات العربية"; setText(d.getString("name") ?: "") }
        val edPhone = EditText(this).apply { hint = "رقم التواصل"; setText(d.getString("phone") ?: "") }
        val edMsg   = EditText(this).apply { hint = "رسالة تظهر للمتصل"; setText(d.getString("message") ?: "") }
        box.addView(edName); box.addView(edPhone); box.addView(edMsg)

        AlertDialog.Builder(this)
            .setTitle("تعديل: ${d.id}")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                db.collection("codes").document(d.id)
                    .update(
                        "name", edName.text.toString().trim(),
                        "phone", edPhone.text.toString().trim(),
                        "message", edMsg.text.toString().trim()
                    )
                    .addOnSuccessListener { Toast.makeText(this, "اتحفظ التعديل", Toast.LENGTH_SHORT).show() }
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "فشل الحفظ: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmDelete(code: String) {
        AlertDialog.Builder(this)
            .setTitle("حذف الكود $code")
            .setMessage("هيتشال نهائي والمتصل مش هيعرف يوصل بيك بعد كده. متأكد؟")
            .setPositiveButton("حذف") { _, _ ->
                db.collection("codes").document(code).delete()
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
                    .addOnSuccessListener {
                        Toast.makeText(this, "تم رفع توكن الإشعارات", Toast.LENGTH_SHORT).show()
                    }
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "فشل رفع التوكن: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "فشل جلب التوكن: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    override fun onDestroy() {
        carsReg?.remove(); callsReg?.remove()
        super.onDestroy()
    }
}
