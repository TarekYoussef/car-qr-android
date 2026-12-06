package com.qrmask.owner
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth

class AuthActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var edEmail: EditText
    private lateinit var edPass: EditText
    private lateinit var btnLogin: Button
    private lateinit var btnSignup: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun field(hint: String, password: Boolean = false) = EditText(this).apply {
        this.hint = hint
        if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private fun friendly(e: Exception?): String {
        val m = e?.message ?: ""
        return when {
            m.contains("already in use", true)      -> "الإيميل ده مسجل قبل كده - سجّل دخول"
            m.contains("no user record", true)      -> "مفيش حساب بالإيميل ده - سجّل الأول"
            m.contains("password is invalid", true) -> "البريد أو كلمة المرور غلط"
            m.contains("credential", true)          -> "البريد أو كلمة المرور غلط"
            m.contains("network", true)             -> "مشكلة اتصال بالإنترنت - جرب تاني"
            m.contains("too many requests", true)   -> "محاولات كتير - استنى دقيقة وجرب تاني"
            else -> m.ifBlank { "حصل خطأ - جرب تاني" }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = FirebaseAuth.getInstance()
        title = "Car QR Sticker"

        // لو داخل ومؤكد من قبل - ادخل على طول
        val current = auth.currentUser
        if (current != null && current.isEmailVerified) {
            startActivity(Intent(this, MainActivity::class.java))
            finish(); return
        }
        // لو داخل بس مش مؤكد - اخرجه الأول
        if (current != null) auth.signOut()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }

        box.addView(TextView(this).apply {
            text = "سجّل دخول أو أنشئ حساب جديد"
            textSize = 18f
        })

        edEmail = field("البريد الإلكتروني")
        edPass  = field("كلمة المرور (6 أحرف على الأقل)", true)

        btnLogin = Button(this).apply { text = "دخول" }
        btnLogin.setOnClickListener { login() }

        btnSignup = Button(this).apply { text = "إنشاء حساب جديد" }
        btnSignup.setOnClickListener { signup() }

        val tvForgot = TextView(this).apply {
            text = "نسيت كلمة المرور؟"
            setTextColor(Color.BLUE)
            setPadding(0, dp(16), 0, 0)
        }
        tvForgot.setOnClickListener { forgot() }

        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }

        box.addView(edEmail, p)
        box.addView(edPass, p)
        box.addView(btnLogin, p)
        box.addView(btnSignup, p)
        box.addView(tvForgot, p)

        setContentView(ScrollView(this).apply { addView(box) })
    }

    // إنشاء حساب: بدل فتح MainActivity مباشرة - نبعت رسالة تأكيد ونمنع الدخول قبلها
    private fun signup() {
        val email = edEmail.text.toString().trim()
        val pass = edPass.text.toString()

        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Toast.makeText(this, "اكتب بريد إلكتروني صحيح", Toast.LENGTH_SHORT).show(); return
        }
        if (pass.length < 6) {
            Toast.makeText(this, "كلمة المرور لازم 6 أحرف على الأقل", Toast.LENGTH_SHORT).show(); return
        }

        btnSignup.isEnabled = false
        auth.createUserWithEmailAndPassword(email, pass)
            .addOnSuccessListener { result ->
                val user = result.user!!
                user.sendEmailVerification().addOnCompleteListener { t ->
                    if (t.isSuccessful) {
                        auth.signOut()
                        AlertDialog.Builder(this)
                            .setTitle("فعّل بريدك الأول")
                            .setMessage(
                                "بعتنا رسالة تأكيد على:\n$email\n\n" +
                                "افتح الرسالة واضغط على رابط التأكيد، وبعدين ارجع للتطبيق وسجّل دخول عادي."
                            )
                            .setPositiveButton("فتح تطبيق البريد") { _, _ ->
                                try {
                                    startActivity(Intent(Intent.ACTION_MAIN)
                                        .addCategory(Intent.CATEGORY_APP_EMAIL))
                                } catch (e: Exception) {
                                    Toast.makeText(this, "افتح تطبيق البريد يدوياً", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .setNegativeButton("تمام", null)
                            .show()
                    } else {
                        // الحساب اتعمل بس الرسالة ما بعتتش - نمسحه عشان يسجل تاني نظيف
                        user.delete().addOnCompleteListener {
                            auth.signOut()
                            Toast.makeText(this,
                                "فشل إرسال رسالة التأكيد - سجّل تاني من الأول: ${t.exception?.message}",
                                Toast.LENGTH_LONG).show()
                        }
                    }
                    btnSignup.isEnabled = true
                }
            }
            .addOnFailureListener { e ->
                btnSignup.isEnabled = true
                Toast.makeText(this, friendly(e), Toast.LENGTH_LONG).show()
            }
    }

    // تسجيل الدخول: ممنوع غير بعد تأكيد البريد
    private fun login() {
        val email = edEmail.text.toString().trim()
        val pass = edPass.text.toString()
        if (email.isEmpty() || pass.isEmpty()) {
            Toast.makeText(this, "اكتب البريد وكلمة المرور", Toast.LENGTH_SHORT).show(); return
        }
        btnLogin.isEnabled = false
        auth.signInWithEmailAndPassword(email, pass)
            .addOnSuccessListener { result ->
                btnLogin.isEnabled = true
                val user = result.user!!
                if (user.isEmailVerified) {
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                } else {
                    auth.signOut()
                    AlertDialog.Builder(this)
                        .setTitle("بريدك مش متأكد")
                        .setMessage("اضغط رابط التأكيد اللي بعناه على $email الأول.\nلو الرسالة وصلتش نقدر نبعتهم تاني.")
                        .setPositiveButton("إعادة الإرسال") { _, _ -> resendVerification(email, pass) }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            }
            .addOnFailureListener { e ->
                btnLogin.isEnabled = true
                Toast.makeText(this, friendly(e), Toast.LENGTH_LONG).show()
            }
    }

    // إعادة إرسال رسالة التأكيد (دخول مؤقت، إرسال، خروج)
    private fun resendVerification(email: String, pass: String) {
        auth.signInWithEmailAndPassword(email, pass)
            .addOnSuccessListener { r ->
                r.user!!.sendEmailVerification().addOnCompleteListener { t ->
                    auth.signOut()
                    Toast.makeText(this,
                        if (t.isSuccessful) "اتبعتت رسالة جديدة - شوف البريد (وضيفنا على Spam لو مش موجودة)"
                        else "فشل الإرسال: ${t.exception?.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, friendly(e), Toast.LENGTH_LONG).show()
            }
    }

    private fun forgot() {
        val email = edEmail.text.toString().trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Toast.makeText(this, "اكتب بريدك الأول", Toast.LENGTH_SHORT).show(); return
        }
        auth.sendPasswordResetEmail(email).addOnCompleteListener { t ->
            Toast.makeText(this,
                if (t.isSuccessful) "بعتنا رسالة استعادة على $email - افتح الرابط وحدد كلمة مرور جديدة"
                else "فشل الإرسال: ${t.exception?.message}",
                Toast.LENGTH_LONG).show()
        }
    }
}
