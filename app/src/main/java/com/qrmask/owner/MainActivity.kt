package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {

    private var carId = ""
    private var dlg: Dialog? = null

    private lateinit var emailText: TextView
    private lateinit var carIdText: TextView
    private lateinit var statusText: TextView
    private lateinit var registerCard: LinearLayout
    private lateinit var carIdInput: EditText
    private lateinit var saveCarButton: Button
    private lateinit var qrButton: Button
    private lateinit var refreshButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser
        if (user == null) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
            return
        }
        if (!user.isEmailVerified) {
            startActivity(
                Intent(this, VerifyActivity::class.java).putExtra("email", user.email ?: "")
            )
            finish()
            return
        }

        window.statusBarColor = 0xFF0B1220.toInt()
        window.navigationBarColor = 0xFF0B1220.toInt()

        carId = getSharedPreferences("qrmask", MODE_PRIVATE).getString("carId", "") ?: ""

        buildUi(user.email ?: "")

        if (carId.isNotEmpty()) showRegistered() else showNeedsRegistration()

        restoreCarIdIfNeeded(user.uid)
        askNotificationPermission()
    }

    // ================= الواجهة =================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun box(bg: Int, radius: Int, stroke: Int? = null, strokeW: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(strokeW), stroke)
        }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun addCol(
        parent: LinearLayout,
        view: View,
        top: Int,
        width: Int = ViewGroup.LayoutParams.MATCH_PARENT,
        height: Int = ViewGroup.LayoutParams.WRAP_CONTENT
    ) {
        parent.addView(
            view,
            LinearLayout.LayoutParams(width, height).apply { topMargin = dp(top) }
        )
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun buildUi(email: String) {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFF0B1220.toInt())

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(24), dp(20), dp(32))
        scroll.addView(
            col,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(scroll)

        addCol(col, label("QR Mask", 30f, 0xFFF1F5F9.toInt(), true), 12)
        addCol(col, label("لوحة مالك السيارة", 14f, 0xFF94A3B8.toInt()), 4)

        // بطاقة ملف الحساب
        val accountCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(0xFF131C2E.toInt(), 20, 0xFF2A3A55.toInt())
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        addCol(col, accountCard, 24)

        accountCard.addView(label("ملف الحساب", 13f, 0xFF94A3B8.toInt()))
        emailText = label(email, 16f, 0xFFF1F5F9.toInt(), true)
        addCol(accountCard, emailText, 6)
        carIdText = label("", 14f, 0xFF94A3B8.toInt())
        addCol(accountCard, carIdText, 4)

        refreshButton = label("تحديث اتصال الإشعارات", 14f, 0xFF38BDF8.toInt())
        refreshButton.setPadding(0, dp(10), 0, 0)
        refreshButton.setOnClickListener { refreshConnection() }
        accountCard.addView(refreshButton)

        val logout = label("تسجيل الخروج", 14f, 0xFFEF4444.toInt())
        logout.setPadding(0, dp(8), 0, 0)
        logout.setOnClickListener {
            FirebaseAuth.getInstance().signOut()
            startActivity(
                Intent(this, AuthActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
        }
        accountCard.addView(logout)

        // بطاقة تسجيل السيارة
        registerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(0xFF131C2E.toInt(), 20, 0xFF2A3A55.toInt())
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        addCol(col, registerCard, 16)

        registerCard.addView(label("سجّل سيارتك", 15f, 0xFFF1F5F9.toInt(), true))
        addCol(
            registerCard,
            label(
                "اكتب كود سيارتك — إن لم يكن موجوداً في قاعدة البيانات سيتم إنشاؤه وتسجيله تلقائياً",
                13f,
                0xFF94A3B8.toInt()
            ),
            6
        )

        carIdInput = EditText(this).apply {
            hint = "كود السيارة carId"
            setTextColor(0xFFF1F5F9.toInt())
            setHintTextColor(0xFF94A3B8.toInt())
            textSize = 15f
            setSingleLine(true)
            background = box(0xFF0B1220.toInt(), 14, 0xFF2A3A55.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        addCol(registerCard, carIdInput, 14)

        saveCarButton = Button(this).apply {
            text = "تسجيل السيارة"
            setTextColor(0xFF05243A.toInt())
            textSize = 16f
            transformationMethod = null
            stateListAnimator = null
            background = box(0xFF38BDF8.toInt(), 16)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        saveCarButton.setOnClickListener { registerCar() }
        addCol(registerCard, saveCarButton, 16)

        statusText = label("", 15f, 0xFF94A3B8.toInt())
        statusText.gravity = Gravity.CENTER
        addCol(col, statusText, 22)

        qrButton = Button(this).apply {
            text = "أنشئ رمز QR لسيارتك"
            setTextColor(0xFF05243A.toInt())
            textSize = 16f
            transformationMethod = null
            stateListAnimator = null
            background = box(0xFF38BDF8.toInt(), 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        qrButton.setOnClickListener { showQrDialog() }
        addCol(col, qrButton, 12, ViewGroup.LayoutParams.MATCH_PARENT, dp(56))

        addCol(
            col,
            label(
                "بعد إنشاء الرمز: شاركه أو اطبعه وألصقه على زجاج سيارتك — من يمسحه يتصل بك بدون أن يرى رقمك أبداً.",
                13f,
                0xFF94A3B8.toInt()
            ),
            14
        )
    }

    private fun showRegistered() {
        registerCard.visibility = View.GONE
        carIdText.text = "السيارة المسجّلة: $carId"
        statusText.text = "الحالة: مسجّل وجاهز لاستقبال المكالمات"
        statusText.setTextColor(0xFF22C55E.toInt())
        refreshButton.visibility = View.VISIBLE
    }

    private fun showNeedsRegistration() {
        registerCard.visibility = View.VISIBLE
        carIdText.text = "لا توجد سيارة مسجّلة بعد"
        statusText.text = "الحالة: سجّل سيارتك أولاً لتفعيل المكالمات"
        statusText.setTextColor(0xFFF59E0B.toInt())
        refreshButton.visibility = View.GONE
    }

    // ================= المنطق =================

    private fun registerCar() {
        val input = carIdInput.text.toString().trim()
        if (input.isEmpty()) {
            toast("اكتب كود السيارة أولاً")
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser!!.uid
        saveCarButton.isEnabled = false
        saveCarButton.text = "جارٍ التسجيل..."
        val reset: () -> Unit = {
            saveCarButton.isEnabled = true
            saveCarButton.text = "تسجيل السيارة"
        }

        val db = FirebaseFirestore.getInstance()
        db.collection("cars").document(input).get()
            .addOnSuccessListener { doc ->
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token ->
                        if (doc.exists()) {
                            db.collection("cars").document(input)
                                .update(mapOf("ownerToken" to token, "ownerUid" to uid))
                                .addOnSuccessListener { linkUser(input, uid) }
                                .addOnFailureListener { e ->
                                    reset()
                                    toast("فشل التسجيل: ${e.message}")
                                }
                        } else {
                            db.collection("cars").document(input)
                                .set(
                                    mapOf(
                                        "ownerToken" to token,
                                        "ownerUid" to uid,
                                        "active" to true,
                                        "createdAt" to FieldValue.serverTimestamp()
                                    )
                                )
                                .addOnSuccessListener { linkUser(input, uid) }
                                .addOnFailureListener { e ->
                                    reset()
                                    toast("فشل إنشاء السيارة: ${e.message}")
                                }
                        }
                    }
                    .addOnFailureListener {
                        reset()
                        toast("تعذر جلب توكن الإشعارات")
                    }
            }
            .addOnFailureListener {
                reset()
                toast("تحقق من اتصال الإنترنت")
            }
    }

    private fun linkUser(input: String, uid: String) {
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .set(mapOf("carId" to input), SetOptions.merge())
            .addOnCompleteListener {
                carId = input
                getSharedPreferences("qrmask", MODE_PRIVATE)
                    .edit().putString("carId", input).apply()
                showRegistered()
                toast("تم تسجيل السيارة بنجاح")
            }
    }

    private fun refreshConnection() {
        if (carId.isEmpty()) return
        toast("جارٍ التحديث...")
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                FirebaseFirestore.getInstance().collection("cars").document(carId)
                    .update("ownerToken", token)
                    .addOnSuccessListener { toast("تم تحديث اتصال الإشعارات") }
                    .addOnFailureListener { toast("فشل التحديث") }
            }
            .addOnFailureListener { toast("تعذر جلب التوكن") }
    }

    private fun restoreCarIdIfNeeded(uid: String) {
        if (carId.isNotEmpty()) return
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                val saved = doc.getString("carId")
                if (!saved.isNullOrEmpty() && carId.isEmpty()) {
                    carId = saved
                    getSharedPreferences("qrmask", MODE_PRIVATE)
                        .edit().putString("carId", saved).apply()
                    showRegistered()
                }
            }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
    }

    // ================= رمز QR =================

    private fun generateQr(text: String, size: Int): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val w = matrix.width
        val pixels = IntArray(w * w)
        for (y in 0 until w) {
            for (x in 0 until w) {
                pixels[y * w + x] =
                    if (matrix.get(x, y)) 0xFF0B1220.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        return Bitmap.createBitmap(pixels, w, w, Bitmap.Config.ARGB_8888)
    }

    private fun showQrDialog() {
        if (carId.isEmpty()) {
            toast("سجّل سيارتك أولاً")
            return
        }
        val url = "https://qrmask.web.app/c/$carId"
        val bmp = try {
            generateQr(url, 900)
        } catch (e: Exception) {
            toast("تعذر إنشاء الرمز: ${e.message}")
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = box(0xFFFFFFFF.toInt(), 24)
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }

        val title = label("ملصق QR للسيارة", 18f, 0xFF0B1220.toInt(), true)
        title.gravity = Gravity.CENTER
        container.addView(title)

        val iv = ImageView(this)
        iv.setImageBitmap(bmp)
        container.addView(
            iv,
            LinearLayout.LayoutParams(dp(280), dp(280)).apply { topMargin = dp(16) }
        )

        val urlText = label(url, 13f, 0xFF334155.toInt())
        urlText.gravity = Gravity.CENTER
        container.addView(
            urlText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }

        val share = Button(this).apply {
            text = "مشاركة الملصق"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            transformationMethod = null
            stateListAnimator = null
            background = box(0xFF0B1220.toInt(), 16)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        share.setOnClickListener { shareQr(bmp) }
        row.addView(
            share,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(8) }
        )

        val close = Button(this).apply {
            text = "إغلاق"
            setTextColor(0xFF0B1220.toInt())
            textSize = 15f
            transformationMethod = null
            stateListAnimator = null
            background = box(0xFFE2E8F0.toInt(), 16)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        close.setOnClickListener { dlg?.dismiss() }
        row.addView(
            close,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(8) }
        )

        container.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
        )

        dlg = Dialog(this)
        dlg?.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg?.setContentView(container)
        dlg?.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg?.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg?.show()
    }

    private fun shareQr(bmp: Bitmap) {
        try {
            val dir = File(filesDir, "qr")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "car-qr.png")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "com.qrmask.owner.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_TEXT,
                    "ملصق QR للتواصل بشأن سيارتي: https://qrmask.web.app/c/$carId"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "مشاركة الملصق"))
        } catch (e: Exception) {
            toast("تعذر المشاركة: ${e.message}")
        }
    }
}
