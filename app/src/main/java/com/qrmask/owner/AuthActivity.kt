package com.qrmask.owner

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore

class AuthActivity : Activity() {

    private var registerMode = false

    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var actionButton: Button
    private lateinit var toggleText: TextView
    private lateinit var errorText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF0B1220.toInt()
        window.navigationBarColor = 0xFF0B1220.toInt()
        buildUi()
        actionButton.setOnClickListener { submit() }
        toggleText.setOnClickListener { toggleMode() }
    }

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

    private fun addCol(parent: LinearLayout, view: View, top: Int) {
        parent.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(top) }
        )
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFF0B1220.toInt())

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(24), dp(24), dp(24), dp(24))
        scroll.addView(
            col,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(scroll)

        val title = label("QR Mask", 34f, 0xFFF1F5F9.toInt(), true)
        title.gravity = Gravity.CENTER
        addCol(col, title, 48)

        val sub = label("حماية سيارتك وخصوصيتك", 15f, 0xFF94A3B8.toInt())
        sub.gravity = Gravity.CENTER
        addCol(col, sub, 8)

        emailInput = EditText(this).apply {
            hint = "البريد الإلكتروني"
            setTextColor(0xFFF1F5F9.toInt())
            setHintTextColor(0xFF94A3B8.toInt())
            textSize = 15f
            setSingleLine(true)
            background = box(0xFF131C2E.toInt(), 14, 0xFF2A3A55.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        addCol(col, emailInput, 40)

        passwordInput = EditText(this).apply {
            hint = "كلمة المرور (6 أحرف على الأقل)"
            setTextColor(0xFFF1F5F9.toInt())
            setHintTextColor(0xFF94A3B8.toInt())
            textSize = 15f
            setSingleLine(true)
            background = box(0xFF131C2E.toInt(), 14, 0xFF2A3A55.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        addCol(col, passwordInput, 14)

        actionButton = Button(this).apply {
            text = "تسجيل الدخول"
            setTextColor(0xFF05243A.toInt())
            textSize = 16f
            transformationMethod = null
            stateListAnimator = null
            background = box(0xFF38BDF8.toInt(), 16)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        addCol(col, actionButton, 28)

        toggleText = label("ليس لدي حساب — إنشاء حساب جديد", 14f, 0xFF38BDF8.toInt())
        toggleText.gravity = Gravity.CENTER
        toggleText.setPadding(0, dp(8), 0, dp(8))
        addCol(col, toggleText, 6)

        errorText = label("", 14f, 0xFFEF4444.toInt())
        errorText.gravity = Gravity.CENTER
        addCol(col, errorText, 6)
    }

    private fun toggleMode() {
        registerMode = !registerMode
        actionButton.text = if (registerMode) "إنشاء الحساب" else "تسجيل الدخول"
        toggleText.text =
            if (registerMode) "لدي حساب بالفعل — تسجيل الدخول"
            else "ليس لدي حساب — إنشاء حساب جديد"
        errorText.text = ""
    }

    private fun submit() {
        val email = emailInput.text.toString().trim()
        val pass = passwordInput.text.toString()

        if (!email.contains("@") || !email.contains(".")) {
            errorText.text = "اكتب بريداً إلكترونياً صحيحاً"
            return
        }
        if (pass.length < 6) {
            errorText.text = "كلمة المرور يجب أن تكون 6 أحرف على الأقل"
            return
        }

        errorText.text = ""
        actionButton.isEnabled = false
        actionButton.text = "جارٍ المعالجة..."

        val auth = FirebaseAuth.getInstance()
        if (registerMode) {
            auth.createUserWithEmailAndPassword(email, pass)
                .addOnSuccessListener { result ->
                    val uid = result.user?.uid
                    if (uid == null) {
                        fail(Exception("تعذر إنشاء الحساب"))
                        return@addOnSuccessListener
                    }
                    FirebaseFirestore.getInstance().collection("users").document(uid)
                        .set(
                            mapOf(
                                "email" to email,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                        )
                        .addOnCompleteListener {
                            val u = FirebaseAuth.getInstance().currentUser
                            if (u != null) {
                                u.sendEmailVerification()
                                    .addOnCompleteListener { openVerify(email) }
                            } else {
                                openVerify(email)
                            }
                        }
                }
                .addOnFailureListener { fail(it) }
        } else {
            auth.signInWithEmailAndPassword(email, pass)
                .addOnSuccessListener { result ->
                    val u = result.user
                    if (u != null && !u.isEmailVerified) {
                        openVerify(u.email ?: email)
                    } else {
                        goMain()
                    }
                }
                .addOnFailureListener { fail(it) }
        }
    }

    private fun openVerify(email: String) {
        startActivity(
            Intent(this, VerifyActivity::class.java).putExtra("email", email)
        )
        finish()
    }

    private fun fail(e: Exception) {
        actionButton.isEnabled = true
        actionButton.text = if (registerMode) "إنشاء الحساب" else "تسجيل الدخول"
        val m = e.message ?: ""
        errorText.text = when {
            m.contains("already in use", true) -> "هذا البريد مسجّل بالفعل — سجّل الدخول"
            m.contains("badly formatted", true) || m.contains("invalid email", true) ->
                "صيغة البريد الإلكتروني غير صحيحة"
            m.contains("weak password", true) -> "كلمة المرور ضعيفة — 6 أحرف على الأقل"
            m.contains("password is invalid", true) ||
                m.contains("no user record", true) ||
                m.contains("INVALID_LOGIN_CREDENTIALS", true) ||
                m.contains("credential", true) -> "البريد الإلكتروني أو كلمة المرور غير صحيحة"
            m.contains("network", true) -> "تحقق من اتصال الإنترنت"
            m.contains("operation-not-allowed", true) ->
                "فعّل Email/Password من Firebase Console أولاً"
            m.contains("too many requests", true) ->
                "محاولات كثيرة — انتظر دقيقة ثم أعد المحاولة"
            else -> "تعذر إتمام العملية: $m"
        }
    }

    private fun goMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
